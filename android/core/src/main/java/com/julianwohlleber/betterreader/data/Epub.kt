package com.julianwohlleber.betterreader.data

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipFile

/**
 * An EPUB, read into the same structure the shipped books come in.
 *
 * Small on purpose: this reads well-formed EPUBs, which is what betterWeb
 * makes — one chapter per file of the spine, one section per heading. It is not
 * the iOS importer, which spends most of its thousand lines on scans and on
 * files that are not what they claim to be.
 *
 * Pictures and their captions are left out. A page here is text on two tones,
 * and a caption read aloud without its picture is a sentence about nothing.
 */
internal object Epub {

    private const val MAX_ENTRY = 20_000_000L

    private val HEADINGS = setOf("h1", "h2", "h3", "h4", "h5", "h6")
    private val BLOCKS = HEADINGS + setOf(
        "p", "li", "blockquote", "pre", "tr", "div", "section", "header", "main",
        "article", "ul", "ol", "table", "dt", "dd", "hr", "body",
    )
    private val SKIPPED = setOf("head", "script", "style", "nav", "figure", "svg", "math")

    fun read(file: File): CorpusFile = ZipFile(file).use { zip ->
        val opfPath = parse(zip, "META-INF/container.xml") { parser ->
            var path: String? = null
            parser.eachTag { if (it == "rootfile" && path == null) path = parser.getAttributeValue(null, "full-path") }
            path
        } ?: throw IOException("no package document")

        var title = ""
        val manifest = HashMap<String, String>()
        val spine = ArrayList<String>()
        parse(zip, opfPath) { parser ->
            parser.eachTag { tag ->
                when (tag) {
                    "title" -> if (title.isEmpty()) title = parser.nextText().trim()
                    "item" -> manifest[parser.getAttributeValue(null, "id").orEmpty()] =
                        parser.getAttributeValue(null, "href").orEmpty()
                    "itemref" -> parser.getAttributeValue(null, "idref")?.let(spine::add)
                }
            }
        }

        val folder = opfPath.substringBeforeLast('/', "")
        val chapters = spine.mapNotNull { manifest[it] }.mapIndexedNotNull { index, href ->
            val path = if (folder.isEmpty()) href else "$folder/$href"
            val sections = parse(zip, path) { sections(it) }
            if (sections.isEmpty()) null
            else CorpusChapter(
                title = if (spine.size == 1) title
                else sections.firstOrNull { it.title.isNotEmpty() }?.title ?: "${index + 1}",
                sections = sections,
            )
        }
        CorpusFile(edition = title, chapters = chapters)
    }

    private fun sections(parser: XmlPullParser): List<CorpusSection> {
        val out = ArrayList<CorpusSection>()
        var heading = ""
        var paragraphs = ArrayList<String>()
        var looks = ArrayList<Look>()
        val text = StringBuilder()
        // The role the tag just opened gives the text up to its end. Lists and
        // quotes hold for everything inside them.
        var role = Role.BODY
        var quotes = 0
        val lists = ArrayList<Int?>()   // the running number, or null for bullets
        var mark = ""

        fun closeParagraph() {
            val line = text.replace(WHITESPACE, " ").trim()
            text.setLength(0)
            if (line.isEmpty()) return
            val look = when {
                role != Role.BODY -> Look(role)
                lists.isNotEmpty() -> Look(Role.ITEM, mark, lists.size - 1)
                quotes > 0 -> Look(Role.QUOTE)
                else -> Look.PLAIN
            }
            // Only the first paragraph of an item carries its bullet.
            if (look.role == Role.ITEM) mark = ""
            // betterWeb puts author and date below the lead. They belong to
            // the head of the page, and the lead to the text.
            val at = if (look.role == Role.META && looks.lastOrNull() == Look.PLAIN) paragraphs.size - 1
            else paragraphs.size
            paragraphs.add(at, line)
            looks.add(at, look)
        }

        fun closeSection() {
            if (paragraphs.isNotEmpty()) {
                out.add(CorpusSection(number = out.size + 1, title = heading, paragraphs = paragraphs, looks = looks))
            }
            paragraphs = ArrayList()
            looks = ArrayList()
        }

        var event = parser.next()
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> when (val tag = parser.name) {
                    in SKIPPED -> skip(parser)
                    "br" -> text.append(' ')
                    "td", "th" -> if (text.isNotBlank()) text.append(", ")
                    in BLOCKS -> {
                        closeParagraph()
                        // The title of the page is where it begins, not a
                        // section of its own above an empty one.
                        if (tag in HEADINGS && tag != "h1") closeSection()
                        when (tag) {
                            "h1" -> role = Role.TITLE
                            "h2" -> role = Role.HEADING
                            in HEADINGS -> role = Role.SUBHEADING
                            "blockquote" -> quotes++
                            "ul" -> lists.add(null)
                            "ol" -> lists.add(parser.getAttributeValue(null, "start")?.toIntOrNull() ?: 1)
                            "li" -> if (lists.isNotEmpty()) {
                                val number = lists.last()
                                mark = if (number == null) "•" else "$number."
                                if (number != null) lists[lists.size - 1] = number + 1
                            }
                            "p" -> role = when (parser.getAttributeValue(null, "class")) {
                                "dach" -> Role.SITE
                                "zeile" -> Role.META
                                else -> Role.BODY
                            }
                        }
                    }
                }
                XmlPullParser.TEXT -> text.append(parser.text)
                XmlPullParser.END_TAG -> if (parser.name in BLOCKS) {
                    if (parser.name in HEADINGS) heading = text.replace(WHITESPACE, " ").trim()
                    closeParagraph()
                    when (parser.name) {
                        in HEADINGS, "p" -> role = Role.BODY
                        "blockquote" -> quotes--
                        "ul", "ol" -> lists.removeAt(lists.size - 1)
                    }
                }
            }
            event = parser.next()
        }
        closeParagraph()
        closeSection()
        return out
    }

    private fun skip(parser: XmlPullParser) {
        var depth = 1
        while (depth > 0) when (parser.next()) {
            XmlPullParser.START_TAG -> depth++
            XmlPullParser.END_TAG -> depth--
            XmlPullParser.END_DOCUMENT -> return
        }
    }

    private inline fun XmlPullParser.eachTag(onTag: (String) -> Unit) {
        while (next() != XmlPullParser.END_DOCUMENT) if (eventType == XmlPullParser.START_TAG) onTag(name)
    }

    private fun <T> parse(zip: ZipFile, path: String, body: (XmlPullParser) -> T): T {
        val entry = zip.getEntry(path) ?: throw IOException("missing $path")
        if (entry.size > MAX_ENTRY) throw IOException("$path is too large")
        return zip.getInputStream(entry).use { input: InputStream ->
            val parser = Xml.newPullParser()
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
            parser.setInput(input, null)
            body(parser)
        }
    }

    private val WHITESPACE = Regex("\\s+")
}
