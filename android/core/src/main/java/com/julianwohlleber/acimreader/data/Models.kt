package com.julianwohlleber.acimreader.data

import kotlinx.serialization.Serializable

/**
 * A single sentence.
 *
 * The `id` is the global (book-wide) index and doubles as the audio position:
 * the audio engine always knows which sentence it speaks, the reader always
 * knows which sentence is on which page. Keeping that identity is what makes
 * tapping, resuming and follow-the-audio unable to drift.
 */
data class Sentence(
    val id: Int,
    val chapterId: Int,
    /** Global index into [AcimBook.sections]. */
    val sectionId: Int,
    val paragraphId: Int,
    val text: String,
)

/**
 * A sub-chapter. In the Text these are the numbered sections printed as
 * "I. Principles of Miracles". The reader cites a position the way the Course
 * itself is cited: chapter and section, as in 3.III.
 */
data class Section(
    val id: Int,
    val chapterId: Int,
    /** 1-based position within its chapter. */
    val number: Int,
    /** "III", or "" where the source prints no heading. */
    val roman: String,
    val title: String,
    val firstSentenceId: Int,
    /** Inclusive. */
    val lastSentenceId: Int,
)

/** A paragraph bundles consecutive sentences that belong together visually. */
data class Paragraph(
    val id: Int,
    val chapterId: Int,
    val sentenceIds: List<Int>,
    val look: Look = Look.PLAIN,
)

/** What a paragraph is on the page. The shipped books are [Role.BODY] throughout. */
@Serializable
data class Look(
    val role: Role = Role.BODY,
    /** What stands before a list item: a bullet or its number. */
    val mark: String = "",
    /** How deep a list item sits, 0 for the outermost list. */
    val level: Int = 0,
) {
    companion object { val PLAIN = Look() }
}

enum class Role { BODY, SITE, TITLE, META, HEADING, SUBHEADING, QUOTE, ITEM }

enum class BookPart(val displayName: String) {
    TEXT("Text"),
    WORKBOOK("Workbook"),
    MANUAL("Manual"),
    UNKNOWN("Book");

    companion object {
        fun from(raw: String): BookPart =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: UNKNOWN
    }
}

data class Chapter(
    val id: Int,
    val part: BookPart,
    /** Chapter / lesson number, 0 when untitled. */
    val number: Int,
    val title: String,
    val firstSentenceId: Int,
    /** Inclusive. */
    val lastSentenceId: Int,
)

/**
 * The parsed, page-less book.
 *
 * Pages are derived on demand, against the real viewport, so a font-size change
 * never invalidates the stored model.
 */
class AcimBook(
    val sentences: List<Sentence>,
    val paragraphs: List<Paragraph>,
    val chapters: List<Chapter>,
    val sections: List<Section>,
) {
    val sentenceCount: Int get() = sentences.size

    fun sentence(id: Int): Sentence? = sentences.getOrNull(id)

    fun chapter(id: Int): Chapter? = chapters.getOrNull(id)

    fun section(id: Int): Section? = sections.getOrNull(id)

    private val sectionsByChapter: Map<Int, List<Section>> = sections.groupBy { it.chapterId }

    fun sections(ofChapter: Int): List<Section> = sectionsByChapter[ofChapter].orEmpty()

    fun chapterId(ofSentence: Int): Int = sentence(ofSentence)?.chapterId ?: 0

    /**
     * The one line the reader shows: the Course's own citation plus the
     * chapter's name — "3.I · The Innocent Perception", or just "Introduction"
     * where the source prints no section.
     */
    fun heading(ofSentence: Int): String {
        val sentence = sentence(ofSentence) ?: return ""
        val chapter = chapter(sentence.chapterId) ?: return ""
        return when (chapter.part) {
            BookPart.TEXT -> {
                val here = section(sentence.sectionId)
                if (here != null && here.roman.isNotEmpty()) {
                    "${chapter.number}.${here.roman} · ${chapter.title}"
                } else {
                    chapter.title
                }
            }
            BookPart.WORKBOOK ->
                if (chapter.number > 0) "Lesson ${chapter.number}" else chapter.title
            BookPart.MANUAL ->
                if (chapter.number > 0) "Manual ${chapter.number} · ${chapter.title}" else chapter.title
            BookPart.UNKNOWN -> chapter.title
        }
    }

    /**
     * Which sub-chapter of its chapter a sentence is in, and how many there are
     * — the footer draws one mark per sub-chapter.
     */
    fun sectionPosition(ofSentence: Int): Pair<Int, Int> {
        val sentence = sentence(ofSentence) ?: return 0 to 1
        val inChapter = sections(sentence.chapterId)
        if (inChapter.isEmpty()) return 0 to 1
        val index = inChapter.indexOfFirst { it.id == sentence.sectionId }.coerceAtLeast(0)
        return index to inChapter.size
    }

    /** Where this chapter sits in the book — the rail under the marks. */
    fun chapterPosition(ofChapter: Int): Pair<Int, Int> {
        val index = chapters.indexOfFirst { it.id == ofChapter }.coerceAtLeast(0)
        return index to chapters.size.coerceAtLeast(1)
    }
}
