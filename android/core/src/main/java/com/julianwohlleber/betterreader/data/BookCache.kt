package com.julianwohlleber.betterreader.data

import android.content.Context
import android.util.Log
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File

/**
 * The parsed book, kept so it is only ever parsed once.
 *
 * Splitting the corpus into sentences costs about six seconds on this phone —
 * not the JSON, which is one and a bit, but ICU's sentence-break rules run over
 * 1.5 M characters. That is inherent: the rules are what make the split right,
 * and a cheaper regex would put the sentence boundaries in the wrong places,
 * which would move the audio positions with them.
 *
 * So it is paid once, at first launch, and written out flat. Later launches
 * read it back in a fraction of a second. The cache is stamped with the size of
 * the asset it came from and a format version, so replacing the corpus or
 * changing the layout invalidates it rather than loading nonsense.
 *
 * Paragraphs are not stored: they are exactly the runs of consecutive sentences
 * that share a paragraph id, so they are rebuilt on the way in. Only what one
 * looks like is written, and only where that is not plain text.
 */
object BookCache {

    private const val TAG = "ReaderCache"
    private const val FORMAT = 3
    private const val MAGIC = 0x424F4F4B   // "BOOK"

    private fun file(context: Context, spec: BookSpec) =
        File(context.filesDir, "book-${spec.id}.bin")

    fun read(context: Context, spec: BookSpec, sourceSize: Long): ParsedBook? {
        val target = file(context, spec)
        if (!target.isFile) return null
        return try {
            val started = System.nanoTime()
            val book = DataInputStream(target.inputStream().buffered(1 shl 16)).use { input ->
                if (input.readInt() != MAGIC) return null
                if (input.readInt() != FORMAT) return null
                if (input.readLong() != sourceSize) return null
                decode(input)
            }
            Log.i(TAG, "read in ${(System.nanoTime() - started) / 1_000_000} ms")
            book
        } catch (error: Throwable) {
            // A half-written or corrupt cache is not worth diagnosing: throw it
            // away and parse the corpus again.
            Log.w(TAG, "unreadable, reparsing", error)
            target.delete()
            null
        }
    }

    fun write(context: Context, book: ParsedBook, spec: BookSpec, sourceSize: Long) {
        val target = file(context, spec)
        val temporary = File(target.parentFile, "book-${spec.id}.bin.part")
        try {
            val started = System.nanoTime()
            DataOutputStream(temporary.outputStream().buffered(1 shl 16)).use { output ->
                output.writeInt(MAGIC)
                output.writeInt(FORMAT)
                output.writeLong(sourceSize)
                encode(output, book)
            }
            // Renamed into place, so an interrupted write never leaves a file
            // that looks complete.
            if (!temporary.renameTo(target)) temporary.delete()
            Log.i(TAG, "written in ${(System.nanoTime() - started) / 1_000_000} ms")
        } catch (error: Throwable) {
            Log.w(TAG, "could not write", error)
            temporary.delete()
        }
    }

    /** For a text that has left the device. */
    fun forget(context: Context, spec: BookSpec) {
        file(context, spec).delete()
    }

    private fun encode(output: DataOutputStream, book: ParsedBook) {
        output.writeInt(book.sentences.size)
        for (sentence in book.sentences) {
            output.writeInt(sentence.chapterId)
            output.writeInt(sentence.sectionId)
            output.writeInt(sentence.paragraphId)
            output.writeUTF(sentence.text)
        }
        output.writeInt(book.sections.size)
        for (section in book.sections) {
            output.writeInt(section.chapterId)
            output.writeInt(section.number)
            output.writeUTF(section.roman)
            output.writeUTF(section.title)
            output.writeInt(section.firstSentenceId)
            output.writeInt(section.lastSentenceId)
        }
        output.writeInt(book.chapters.size)
        for (chapter in book.chapters) {
            output.writeUTF(chapter.part.name)
            output.writeInt(chapter.number)
            output.writeUTF(chapter.title)
            output.writeInt(chapter.firstSentenceId)
            output.writeInt(chapter.lastSentenceId)
        }
        val set = book.paragraphs.filter { it.look != Look.PLAIN }
        output.writeInt(set.size)
        for (paragraph in set) {
            output.writeInt(paragraph.id)
            output.writeUTF(paragraph.look.role.name)
            output.writeUTF(paragraph.look.mark)
            output.writeInt(paragraph.look.level)
        }
    }

    private fun decode(input: DataInputStream): ParsedBook {
        val sentenceCount = input.readInt()
        val sentences = ArrayList<Sentence>(sentenceCount)
        val paragraphs = ArrayList<Paragraph>(sentenceCount / 6)
        var openParagraph = -1
        var openIds = ArrayList<Int>()

        for (id in 0 until sentenceCount) {
            val chapterId = input.readInt()
            val sectionId = input.readInt()
            val paragraphId = input.readInt()
            val text = input.readUTF()
            sentences.add(Sentence(id, chapterId, sectionId, paragraphId, text))

            if (paragraphId != openParagraph) {
                if (openParagraph >= 0) {
                    paragraphs.add(Paragraph(openParagraph, sentences[openIds.first()].chapterId, openIds))
                }
                openParagraph = paragraphId
                openIds = ArrayList()
            }
            openIds.add(id)
        }
        if (openParagraph >= 0 && openIds.isNotEmpty()) {
            paragraphs.add(Paragraph(openParagraph, sentences[openIds.first()].chapterId, openIds))
        }

        val sectionCount = input.readInt()
        val sections = ArrayList<Section>(sectionCount)
        for (id in 0 until sectionCount) {
            sections.add(
                Section(
                    id = id,
                    chapterId = input.readInt(),
                    number = input.readInt(),
                    roman = input.readUTF(),
                    title = input.readUTF(),
                    firstSentenceId = input.readInt(),
                    lastSentenceId = input.readInt(),
                )
            )
        }

        val chapterCount = input.readInt()
        val chapters = ArrayList<Chapter>(chapterCount)
        for (id in 0 until chapterCount) {
            chapters.add(
                Chapter(
                    id = id,
                    part = BookPart.valueOf(input.readUTF()),
                    number = input.readInt(),
                    title = input.readUTF(),
                    firstSentenceId = input.readInt(),
                    lastSentenceId = input.readInt(),
                )
            )
        }

        val looks = HashMap<Int, Look>()
        repeat(input.readInt()) {
            looks[input.readInt()] = Look(Role.valueOf(input.readUTF()), input.readUTF(), input.readInt())
        }
        val dressed = if (looks.isEmpty()) paragraphs
        else paragraphs.map { p -> looks[p.id]?.let { p.copy(look = it) } ?: p }

        return ParsedBook(sentences, dressed, chapters, sections)
    }
}
