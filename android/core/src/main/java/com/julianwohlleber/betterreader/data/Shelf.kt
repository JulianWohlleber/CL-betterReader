package com.julianwohlleber.betterreader.data

import java.io.File
import java.util.Locale

/** Which tab of the library a text belongs under. */
enum class Kind { BOOK, ARTICLE }

/**
 * One text the reader can open: a book it ships with, or one sent to it.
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

    /**
     * Two books for each of four fields, and Faust. All of them may be passed
     * on by anybody; `Tools/build_books.py` says why, and builds them.
     */
    val books = listOf(
        // Technology
        shipped("networks", "The Wealth of Networks", "Yochai Benkler", "en", "Yale 2006 · CC BY-NC-SA 2.5"),
        shipped("cathedral", "The Cathedral and the Bazaar", "Eric S. Raymond", "en", "Version 3.0, 2000 · OPL 2.0"),
        // Creativity
        shipped("freeculture", "Free Culture", "Lawrence Lessig", "en", "Penguin 2004 · CC BY-NC 1.0"),
        shipped("intentions", "Intentions", "Oscar Wilde", "en", "Methuen, London 1913"),
        // Art
        shipped("geistige", "Über das Geistige in der Kunst", "Wassily Kandinsky", "de", "Piper, München 1912"),
        shipped("vision", "Vision and Design", "Roger Fry", "en", "Chatto & Windus, London 1920"),
        // Communication
        shipped("controversy", "The Art of Controversy", "Arthur Schopenhauer", "en", "Saunders’ translation, 1896"),
        shipped("massen", "Massenpsychologie und Ich-Analyse", "Sigmund Freud", "de", "Wien 1921"),
        FAUST,
    )

    /** The one opened where nothing else was asked for. */
    val first = books.first()

    private fun shipped(id: String, title: String, author: String, language: String, edition: String) =
        BookSpec(
            id = id,
            asset = "$id.json",
            title = title,
            author = author,
            language = if (language == "en") "en-us" else language,
            locale = if (language == "en") Locale.US else Locale.GERMANY,
            edition = edition,
        )
}
