package com.julianwohlleber.acimreader.data

import java.io.File
import java.util.Locale

/** Which tab of the library a text belongs under. */
enum class Kind { BOOK, ARTICLE }

/**
 * The books the reader ships with.
 *
 * The phone build reads one book and names it in the code; this exists because
 * the e-ink build reads two, and because the second one is the reason the whole
 * engine question was reopened: *Faust I* is German, and the voice that could
 * stream on the November phone spoke English only.
 *
 * [language] is an espeak-ng voice name, and it is what matches a book to a
 * voice — a book is read in its own language or not at all. [locale] is a
 * separate thing: it is what ICU's sentence-break rules are built for, and
 * getting it wrong moves sentence boundaries, which moves the audio positions
 * with them.
 */
data class BookSpec(
    /** Stable key. Reading position and sentence cache are stored under it. */
    val id: String,
    /** File inside `assets/`, for a book the app ships with. */
    val asset: String,
    val title: String,
    val author: String,
    /** espeak-ng voice name: `en-us`, `de`. */
    val language: String,
    /** For `BreakIterator`. */
    val locale: Locale,
    /** One line under the title in the library, from the corpus's own header. */
    val edition: String,
    val kind: Kind = Kind.BOOK,
    /** An EPUB on the device, for a text that arrived later. Wins over [asset]. */
    val file: File? = null,
)

object Shelf {

    val ACIM = BookSpec(
        id = "acim",
        asset = "acim.json",
        title = "A Course in Miracles",
        author = "Helen Schucman",
        language = "en-us",
        locale = Locale.US,
        edition = "First edition, 1975 — Text",
    )

    /**
     * The 1808 Cotta printing, spelling and all: `sey`, `freylich`,
     * `Studirzimmer`. That was decided after listening to both and is recorded
     * in CLAUDE.md — espeak-ng reads the old spellings as written, which is the
     * point, and it has no lexicon to drop them out of.
     */
    val FAUST = BookSpec(
        id = "faust",
        asset = "faust.json",
        title = "Faust I",
        author = "Johann Wolfgang von Goethe",
        language = "de",
        locale = Locale.GERMANY,
        edition = "Cotta, Tübingen 1808",
    )

    val books = listOf(ACIM, FAUST)

    fun byId(id: String?): BookSpec = books.firstOrNull { it.id == id } ?: ACIM
}
