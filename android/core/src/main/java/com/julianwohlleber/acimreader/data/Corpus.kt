package com.julianwohlleber.acimreader.data

import android.content.Context
import android.util.Log
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import java.text.BreakIterator
import java.util.Locale

/**
 * The structured corpus shipped inside the app.
 *
 * Built at development time by `Tools/build_corpus.py` from the English
 * Wikisource transcription of the 1975 first edition, which Wikisource carries
 * under {{PD-US-no-notice}}: the work was distributed without a copyright
 * notice before publication, and the 1975 registration was invalidated in
 * *Penguin Books USA v. New Christian Church of Full Endeavor*,
 * 288 F. Supp. 2d 544 (S.D.N.Y. 2003).
 *
 * Shipping it rather than fetching it at runtime means the reader opens
 * instantly and works offline. The file is the same `acim.json` the iOS target
 * bundles — one copy in the repository, read by both.
 */
@Serializable
internal data class CorpusSection(
    val number: Int = 0,
    val roman: String = "",
    val title: String = "",
    val paragraphs: List<String> = emptyList(),
    /** One for each paragraph, or empty where all of them are plain text. */
    val looks: List<Look> = emptyList(),
)

@Serializable
internal data class CorpusChapter(
    val part: String = "unknown",
    val number: Int = 0,
    val title: String = "",
    val sections: List<CorpusSection> = emptyList(),
)

@Serializable
internal data class CorpusFile(
    val edition: String = "",
    val source: String = "",
    val license: String = "",
    val chapters: List<CorpusChapter> = emptyList(),
)

object Corpus {

    private const val TAG = "ACIMCorpus"

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Turn the structured corpus into the flat model the reader and the audio
     * engine share.
     *
     * Sentences are split with [BreakIterator], which on Android is ICU: it
     * handles abbreviations and quotation marks better than any rule written
     * here would, and it is the counterpart of the `NLTokenizer` the iOS build
     * uses. The two will not always agree on a borderline case, which is fine —
     * the ids only have to be consistent within one platform, because a
     * sentence id is only ever compared against another id from the same parse.
     */
    fun load(context: Context, spec: BookSpec = Shelf.ACIM): AcimBook {
        // The corpus never changes between launches, so its size identifies it.
        val size = spec.file?.length()
            ?: runCatching { context.assets.openFd(spec.asset).length }.getOrDefault(-1L)
        BookCache.read(context, spec, size)?.let { return it }
        val book = parse(context, spec)
        BookCache.write(context, book, spec, size)
        return book
    }

    @OptIn(ExperimentalSerializationApi::class)
    private fun parse(context: Context, spec: BookSpec): AcimBook {
        val started = System.nanoTime()
        // Decoded straight from the asset stream rather than through a String:
        // the file is 2.5 MB, and materialising it costs a UTF-8 decode and a
        // second copy of the whole book before parsing even begins.
        val file = spec.file?.let { Epub.read(it) }
            ?: context.assets.open(spec.asset).use { json.decodeFromStream<CorpusFile>(it) }
        val parsed = System.nanoTime()

        // One iterator for the whole book. Constructing a BreakIterator loads
        // ICU's sentence-break rules, which is far more expensive than running
        // them: building a fresh one for each of the 2572 paragraphs was most
        // of the eight seconds the first version took to open the book.
        // The book's own locale, not the device's and not US English: ICU's
        // rules differ by language, and a boundary in the wrong place moves the
        // audio position with it.
        val breaker = BreakIterator.getSentenceInstance(spec.locale)

        val sentences = ArrayList<Sentence>(20_000)
        val paragraphs = ArrayList<Paragraph>(3_000)
        val sections = ArrayList<Section>(300)
        val chapters = ArrayList<Chapter>(64)

        for ((chapterIndex, chapter) in file.chapters.withIndex()) {
            val chapterFirst = sentences.size

            for (section in chapter.sections) {
                val sectionId = sections.size
                val sectionFirst = sentences.size

                for ((at, paragraphText) in section.paragraphs.withIndex()) {
                    val paragraphId = paragraphs.size
                    val ids = ArrayList<Int>()

                    for (piece in split(paragraphText, breaker)) {
                        sentences.add(
                            Sentence(
                                id = sentences.size,
                                chapterId = chapterIndex,
                                sectionId = sectionId,
                                paragraphId = paragraphId,
                                text = piece,
                            )
                        )
                        ids.add(sentences.size - 1)
                    }

                    if (ids.isEmpty()) continue
                    paragraphs.add(Paragraph(paragraphId, chapterIndex, ids, section.looks.getOrElse(at) { Look.PLAIN }))
                }

                val sectionLast = sentences.size - 1
                if (sectionLast < sectionFirst) continue
                sections.add(
                    Section(
                        id = sectionId,
                        chapterId = chapterIndex,
                        number = section.number,
                        roman = section.roman,
                        title = section.title,
                        firstSentenceId = sectionFirst,
                        lastSentenceId = sectionLast,
                    )
                )
            }

            val chapterLast = sentences.size - 1
            if (chapterLast < chapterFirst) continue
            chapters.add(
                Chapter(
                    id = chapterIndex,
                    part = BookPart.from(chapter.part),
                    number = chapter.number,
                    title = chapter.title,
                    firstSentenceId = chapterFirst,
                    lastSentenceId = chapterLast,
                )
            )
        }

        Log.i(
            TAG,
            "${file.edition}: ${chapters.size} chapters, ${sections.size} sections, " +
                "${paragraphs.size} paragraphs, ${sentences.size} sentences " +
                "(json ${(parsed - started) / 1_000_000} ms, " +
                "split ${(System.nanoTime() - parsed) / 1_000_000} ms)",
        )
        return AcimBook(sentences, paragraphs, chapters, sections)
    }

    /**
     * One paragraph into sentences.
     *
     * Empty pieces are dropped rather than kept: a sentence with nothing in it
     * would be an audio position that cannot be spoken, and the player would
     * stall on it.
     */
    fun split(
        paragraph: String,
        iterator: BreakIterator = BreakIterator.getSentenceInstance(Locale.US),
    ): List<String> {
        val cleaned = paragraph.replace('\n', ' ').trim()
        if (cleaned.isEmpty()) return emptyList()

        iterator.setText(cleaned)
        val out = ArrayList<String>()
        var start = iterator.first()
        var end = iterator.next()
        while (end != BreakIterator.DONE) {
            val piece = cleaned.substring(start, end).trim()
            if (piece.isNotEmpty()) out.add(piece)
            start = end
            end = iterator.next()
        }
        return out.ifEmpty { listOf(cleaned) }
    }
}
