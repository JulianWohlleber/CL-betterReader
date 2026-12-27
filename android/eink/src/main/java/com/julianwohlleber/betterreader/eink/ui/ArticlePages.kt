package com.julianwohlleber.betterreader.eink.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.ParagraphStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.julianwohlleber.betterreader.data.ParsedBook
import com.julianwohlleber.betterreader.data.Look
import com.julianwohlleber.betterreader.data.Role
import com.julianwohlleber.betterreader.eink.ReaderModel
import com.julianwohlleber.betterreader.ui.SENTENCE_TAG
import com.julianwohlleber.betterreader.ui.sentenceAt
import com.julianwohlleber.betterreader.ui.sentenceIds

/*
 * An article, set the way proAction sets its reports: Plex Serif, justified
 * and hyphenated, a headline over a heavy rule, a gap between paragraphs.
 *
 * It is laid out once, whole, and a page is a window onto that one layout.
 * The books are cut into strings instead (ChapterPaginator), and a string that
 * begins in the middle of a paragraph is broken and justified anew: harmless
 * in ragged sans, but here it would drop the hyphen at the foot of a page and
 * leave its last line unjustified.
 */

private const val BAR = "bar"
private const val QUOTE = "quote"
private const val HEAD = "head"

/** Between a bullet and its text. */
private const val SPACE = "\u2002"

/** The side margin. The marker beside the sentence being read stands in it. */
private val Side = 16.dp

/** The setting's default is 21 pt; an article then has proAction's 18 pt. */
private const val SCALE = 18f / 21f

private class Setting(val text: AnnotatedString, val layout: TextLayoutResult, val pages: List<Window>)

/** One page: the lines from [top] to [bottom], in pixels of the whole layout. */
private data class Window(val top: Float, val bottom: Float, val sentences: IntRange)

@Composable
fun ArticlePages(
    model: ReaderModel,
    book: ParsedBook,
    chapterId: Int,
    language: String,
    fontSize: Float,
    sentence: Int,
    showMarker: Boolean,
    onTapSentence: (Int) -> Unit,
) {
    val p = paper()
    val reading by model.reader.currentSentenceId.collectAsStateWithLifecycle()
    val measurer = rememberTextMeasurer(cacheSize = 0)
    val density = LocalDensity.current

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val side = with(density) { Side.toPx() }
        val head = with(density) { 12.dp.toPx() }
        val width = (constraints.maxWidth - 2 * side).toInt()
        val height = constraints.maxHeight - head - with(density) { 4.dp.toPx() }

        val set = remember(book, chapterId, width, height, fontSize) {
            compose(book, chapterId, language, fontSize * SCALE, measurer, width, height, with(density) { 1.sp.toPx() })
        }
        LaunchedEffect(set) { model.setPageSpans(set.pages.map { it.sentences }) }

        // The rule ReadingScreen turns pages by: the first page still holding it.
        val index = set.pages.indexOfFirst { sentence <= it.sentences.last }
            .let { if (it < 0) set.pages.size - 1 else it }
        val page = set.pages.getOrNull(index) ?: return@BoxWithConstraints

        LaunchedEffect(index, if (showMarker) reading else -1) { model.panel.noteRedraw() }

        val words = remember(set, index) {
            val from = set.layout.getOffsetForPosition(Offset(0f, page.top + 1))
            val to = set.layout.getOffsetForPosition(Offset(width.toFloat(), page.bottom - 1))
            set.text.subSequence(from, maxOf(from, to))
        }
        Canvas(
            Modifier
                .fillMaxSize()
                .semantics { text = words }
                .pointerInput(set, index, onTapSentence) {
                    detectTapGestures { at ->
                        val y = (at.y - head + page.top).coerceIn(page.top, page.bottom - 1)
                        set.text.sentenceAt(set.layout.getOffsetForPosition(Offset(at.x - side, y)))
                            ?.let(onTapSentence)
                    }
                },
        ) {
            val shift = head - page.top
            clipRect(top = head, bottom = head + page.bottom - page.top) {
                drawText(set.layout, color = p.ink, topLeft = Offset(side, shift))
                for (bar in set.text.getStringAnnotations(BAR, 0, set.text.length)) {
                    val y = set.layout.getLineTop(set.layout.getLineForOffset(bar.start))
                    drawRect(p.ink, Offset(side, y + shift), Size(width.toFloat(), bar.item.toFloat().dp.toPx()))
                }
                for (quote in set.text.getStringAnnotations(QUOTE, 0, set.text.length)) {
                    val (top, bottom) = set.layout.extent(quote.start until quote.end)
                    drawRect(p.ink, Offset(side, top + shift), Size(3.dp.toPx(), bottom - top))
                }
                // Beside the text, never over it: see PageBody.
                val span = if (showMarker) set.text.rangeOf(reading) else null
                if (span != null) {
                    val (top, bottom) = set.layout.extent(span.first until span.last)
                    drawRect(p.ink, Offset(4.dp.toPx(), top + shift), Size(6.dp.toPx(), bottom - top))
                }
            }
        }
    }
}

private fun TextLayoutResult.extent(of: IntRange): Pair<Float, Float> =
    getLineTop(getLineForOffset(of.first)) to getLineBottom(getLineForOffset(maxOf(of.first, of.last)))

private fun compose(
    book: ParsedBook,
    chapterId: Int,
    language: String,
    size: Float,
    measurer: TextMeasurer,
    width: Int,
    height: Float,
    pxPerSp: Float,
): Setting {
    val print = TextStyle(
        fontFamily = PlexSerif,
        fontSize = size.sp,
        lineHeight = (size * 26 / 18).sp,
        localeList = LocaleList(language),
    )
    // Measured, so that the lines of an item hang exactly under its first word.
    val text = write(book, chapterId, size) { mark ->
        measurer.measure(mark + SPACE, print).getHorizontalPosition(mark.length + 1, true) / pxPerSp
    }
    val layout = measurer.measure(text, print, constraints = Constraints(maxWidth = width.coerceAtLeast(1)))
    return Setting(text, layout, cut(text, layout, height))
}

private fun write(book: ParsedBook, chapterId: Int, size: Float, spOf: (String) -> Float): AnnotatedString {
    val paragraphs = book.paragraphs.filter { it.chapterId == chapterId }
    val headRoles = setOf(Role.SITE, Role.TITLE, Role.META)
    val lastOfHead = paragraphs.takeWhile { it.look.role in headRoles }.lastOrNull()?.id
    val minutes = (paragraphs.sumOf { q -> q.sentenceIds.sumOf { book.sentence(it)!!.text.count { c -> c == ' ' } + 1 } } / 220)
        .coerceAtLeast(1)
    val scale = size / 18

    return buildAnnotatedString {
        /** Compose has no space between paragraphs, so the space is one. */
        fun gap(height: Float, bar: Int = 0) {
            pushStyle(
                ParagraphStyle(
                    lineHeight = height.sp,
                    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
                )
            )
            val start = length
            pushStyle(SpanStyle(fontSize = 1.sp))
            append("\u00A0")
            pop()
            if (bar > 0) addStringAnnotation(BAR, bar.toString(), start, length)
            pop()
        }

        var before: Look? = null
        for (paragraph in paragraphs) {
            val look = paragraph.look
            when {
                before == null || before.role == Role.SITE || look.role == Role.META -> if (before != null) gap(8f)
                look.role == Role.ITEM && before.role == Role.ITEM -> gap(2f)
                look.role == Role.HEADING -> gap(14f)
                else -> gap(8f)
            }
            before = look

            val indent = look.level * 18f
            val start = length
            pushStyle(
                when (look.role) {
                    Role.SITE -> ParagraphStyle(lineHeight = (20 * scale).sp)
                    Role.META -> ParagraphStyle(lineHeight = (18 * scale).sp)
                    Role.TITLE -> heading(33 * scale)
                    Role.HEADING -> heading(27 * scale)
                    Role.SUBHEADING -> heading(26 * scale)
                    Role.QUOTE -> prose.copy(textIndent = TextIndent(13.sp, 13.sp))
                    // Ragged: justified, short lines of a list tear open.
                    Role.ITEM -> prose.copy(
                        textAlign = TextAlign.Start,
                        textIndent = (indent + if (look.mark.isEmpty()) 20f else spOf(look.mark)).let { hang ->
                            TextIndent(if (look.mark.isEmpty()) hang.sp else indent.sp, hang.sp)
                        },
                    )
                    Role.BODY -> prose
                }
            )
            pushStyle(
                when (look.role) {
                    Role.SITE -> SpanStyle(fontFamily = PlexSans, fontSize = (15 * scale).sp)
                    Role.META -> SpanStyle(fontFamily = PlexMono, fontSize = (14 * scale).sp)
                    Role.TITLE -> SpanStyle(fontWeight = FontWeight.SemiBold, fontSize = (28 * scale).sp)
                    Role.HEADING -> SpanStyle(fontWeight = FontWeight.SemiBold, fontSize = (21 * scale).sp)
                    Role.SUBHEADING -> SpanStyle(fontWeight = FontWeight.SemiBold)
                    Role.QUOTE -> SpanStyle(fontStyle = FontStyle.Italic)
                    else -> SpanStyle()
                }
            )
            if (look.role == Role.ITEM && look.mark.isNotEmpty()) append(look.mark + SPACE)
            paragraph.sentenceIds.forEachIndexed { at, id ->
                if (at > 0) append(" ")
                val from = length
                append(book.sentence(id)!!.text)
                addStringAnnotation(SENTENCE_TAG, id.toString(), from, length)
            }
            if (look.role == Role.META) append(" · $minutes Min.")
            pop()
            pop()
            when (look.role) {
                Role.QUOTE -> addStringAnnotation(QUOTE, "", start, length)
                Role.TITLE, Role.HEADING, Role.SUBHEADING -> addStringAnnotation(HEAD, "", start, length)
                else -> Unit
            }
            if (paragraph.id == lastOfHead) {
                gap(6f)
                gap(8f, bar = 3)
            }
        }
    }
}

private val prose = ParagraphStyle(
    textAlign = TextAlign.Justify,
    hyphens = Hyphens.Auto,
    lineBreak = LineBreak.Paragraph,
)

private fun heading(lineHeight: Float) = ParagraphStyle(
    textAlign = TextAlign.Start,
    lineHeight = lineHeight.sp,
    hyphens = Hyphens.None,
    lineBreak = LineBreak.Heading,
)

/** Pages of whole lines. A heading is never the last thing on one. */
private fun cut(text: AnnotatedString, layout: TextLayoutResult, height: Float): List<Window> {
    fun blank(line: Int) = text.text.substring(layout.getLineStart(line), layout.getLineEnd(line)).isBlank()

    // First line of each heading, and the second line of text after it.
    val together = text.getStringAnnotations(HEAD, 0, text.length).map { head ->
        var end = layout.getLineForOffset(head.end - 1)
        var lines = 0
        while (end + 1 < layout.lineCount && lines < 2) if (!blank(++end)) lines++
        layout.getLineForOffset(head.start) to end
    }

    val pages = ArrayList<Window>()
    var line = 0
    while (line < layout.lineCount) {
        // The space between paragraphs does not open a page.
        while (line < layout.lineCount && blank(line)) line++
        if (line >= layout.lineCount) break
        val top = layout.getLineTop(line)
        var last = line
        while (last + 1 < layout.lineCount && layout.getLineBottom(last + 1) - top <= height) last++
        if (last + 1 < layout.lineCount) {
            // Again from the front, because a heading may follow a heading.
            together.firstOrNull { (from, to) -> from > line && last in from until to }?.let { last = it.first - 1 }
        }
        var end = last
        while (end > line && blank(end)) end--
        val ids = text.subSequence(layout.getLineStart(line), layout.getLineEnd(end)).sentenceIds()
        val first = ids.firstOrNull() ?: pages.lastOrNull()?.sentences?.last ?: 0
        pages.add(Window(top, layout.getLineBottom(end), first..(ids.lastOrNull() ?: first)))
        line = last + 1
    }
    return pages
}
