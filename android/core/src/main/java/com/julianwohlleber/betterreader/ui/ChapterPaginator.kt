package com.julianwohlleber.betterreader.ui

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.ParagraphStyle
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.sp
import com.julianwohlleber.betterreader.data.ParsedBook

/** The tag every sentence's characters carry, so a tap resolves to one sentence. */
const val SENTENCE_TAG = "reader.sentence"

/**
 * Breaks a chapter into pages that actually fit the screen.
 *
 * The reader does not scroll: a page holds exactly as much as the viewport can
 * show, so "page 3 of 11" is a real count, not a guess. The measuring is done
 * by the same engine that will draw the text — the chapter is laid out once at
 * the page width, and the resulting line boxes are then cut into page-height
 * groups. Line heights are not uniform, so the cut is made on the real
 * `getLineBottom`, never on a lines-per-page estimate.
 *
 * Pagination is per chapter and cached, because the page counter in the footer
 * is per chapter and because one chapter lays out in a few milliseconds while
 * the whole book would take many seconds.
 *
 * Colour is never applied here. The reading position changes many times a
 * second while the page breaks do not, so the pages hold plain text and each
 * reader tints a copy of them.
 *
 * The text style is passed in rather than taken from a design object, because
 * the two readers do not share one: the phone sets a grotesque at 19sp on a
 * warm off-white, the e-ink reader a larger cut in pure black on pure white.
 * What they do share is that a page is *measured* against the real viewport by
 * the engine that will draw it, never estimated as lines-per-page.
 */
class ChapterPaginator {

    data class Page(
        /** Index within its chapter. */
        val index: Int,
        val chapterId: Int,
        val text: AnnotatedString,
        val sentenceIds: List<Int>,
    ) {
        val firstSentenceId: Int get() = sentenceIds.firstOrNull() ?: 0
        val lastSentenceId: Int get() = sentenceIds.lastOrNull() ?: firstSentenceId
    }

    private data class Key(
        val chapterId: Int,
        val width: Int,
        val height: Int,
        val fontSize: Int,
    )

    private val cache = LinkedHashMap<Key, List<Page>>()

    fun pages(
        chapterId: Int,
        book: ParsedBook,
        measurer: TextMeasurer,
        widthPx: Int,
        heightPx: Int,
        fontSize: Float,
        style: TextStyle,
    ): List<Page> {
        if (widthPx <= 1 || heightPx <= 1) return emptyList()
        val key = Key(chapterId, widthPx, heightPx, (fontSize * 10).toInt())
        cache[key]?.let { return it }

        val built = layOut(chapterId, book, measurer, widthPx, heightPx, fontSize, style)
        cache[key] = built
        // Geometry rarely changes; keep the cache from growing without bound.
        if (cache.size > 12) {
            cache.keys.firstOrNull { it != key }?.let { cache.remove(it) }
        }
        return built
    }

    /** Which page of its chapter a sentence sits on. */
    fun pageIndex(sentenceId: Int, pages: List<Page>): Int {
        for (page in pages) {
            // The sentence may fall in the gap a paragraph break leaves; the
            // page that *ends* after it is still the page it is read on.
            if (sentenceId <= page.lastSentenceId) return page.index
        }
        return (pages.size - 1).coerceAtLeast(0)
    }

    // MARK: - Building

    private fun layOut(
        chapterId: Int,
        book: ParsedBook,
        measurer: TextMeasurer,
        widthPx: Int,
        heightPx: Int,
        fontSize: Float,
        style: TextStyle,
    ): List<Page> {
        val chapter = book.chapter(chapterId) ?: return emptyList()

        val full = buildChapter(book, chapter.firstSentenceId, chapter.lastSentenceId, fontSize)
        if (full.isEmpty()) return emptyList()

        val layout = measurer.measure(
            text = full,
            style = style,
            constraints = Constraints(maxWidth = widthPx),
        )

        val pages = ArrayList<Page>()
        var line = 0
        while (line < layout.lineCount && pages.size < 400) {
            val top = layout.getLineTop(line)
            var last = line
            while (last + 1 < layout.lineCount &&
                layout.getLineBottom(last + 1) - top <= heightPx
            ) last++

            val from = layout.getLineStart(line)
            val to = layout.getLineEnd(last, visibleEnd = false).coerceAtMost(full.length)
            if (to <= from) break

            val slice = full.subSequence(from, to)
            pages.add(
                Page(
                    index = pages.size,
                    chapterId = chapterId,
                    text = slice,
                    sentenceIds = slice.sentenceIds(),
                )
            )
            line = last + 1
        }
        return pages
    }

    /**
     * The chapter as one string, every character of a sentence tagged with that
     * sentence's global id.
     *
     * Separators carry no tag, so a sentence's run begins exactly at its first
     * character: the word marker is an offset into the sentence, and a stray
     * leading space would shift every word in it.
     *
     * Paragraphs are set with an indented first line rather than a gap. Compose
     * has no paragraph-spacing property, and an indent is the older and better
     * typographic answer anyway — it marks the break without opening a hole in
     * the page.
     */
    private fun buildChapter(
        book: ParsedBook,
        firstSentenceId: Int,
        lastSentenceId: Int,
        fontSize: Float,
    ): AnnotatedString = buildAnnotatedString {
        var lastParagraphId = -1
        var open = false

        for (id in firstSentenceId..lastSentenceId) {
            val sentence = book.sentence(id) ?: continue
            val newParagraph = sentence.paragraphId != lastParagraphId

            if (newParagraph) {
                if (open) { pop(); open = false }
                pushStyle(
                    ParagraphStyle(
                        textIndent = if (lastParagraphId < 0) {
                            TextIndent()
                        } else {
                            TextIndent(firstLine = (fontSize * 1.2f).sp)
                        }
                    )
                )
                open = true
            } else {
                append(" ")
            }
            lastParagraphId = sentence.paragraphId

            val start = length
            append(sentence.text)
            addStringAnnotation(SENTENCE_TAG, id.toString(), start, length)
        }
        if (open) pop()
    }
}

/** Every sentence id appearing in this slice, in order, without repeats. */
fun AnnotatedString.sentenceIds(): List<Int> {
    val out = ArrayList<Int>()
    for (range in getStringAnnotations(SENTENCE_TAG, 0, length)) {
        val id = range.item.toIntOrNull() ?: continue
        if (out.lastOrNull() != id) out.add(id)
    }
    return out
}

/** The sentence at a character offset, or the nearest one before it. */
fun AnnotatedString.sentenceAt(offset: Int): Int? {
    val clamped = offset.coerceIn(0, (length - 1).coerceAtLeast(0))
    getStringAnnotations(SENTENCE_TAG, clamped, clamped).firstOrNull()?.let {
        return it.item.toIntOrNull()
    }
    // A tap can land on a separator, which carries no tag. The sentence the
    // reader meant is the one that ends there.
    return getStringAnnotations(SENTENCE_TAG, 0, length)
        .lastOrNull { it.start <= clamped }
        ?.item?.toIntOrNull()
}
