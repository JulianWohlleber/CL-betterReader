package com.julianwohlleber.acimreader.eink.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.julianwohlleber.acimreader.audio.AudioReader
import com.julianwohlleber.acimreader.data.AcimBook
import com.julianwohlleber.acimreader.data.BookSpec
import com.julianwohlleber.acimreader.eink.Keys
import com.julianwohlleber.acimreader.eink.Marker
import com.julianwohlleber.acimreader.eink.Panel
import com.julianwohlleber.acimreader.eink.ReaderModel
import com.julianwohlleber.acimreader.eink.Screen
import com.julianwohlleber.acimreader.ui.ChapterPaginator
import com.julianwohlleber.acimreader.ui.SENTENCE_TAG
import com.julianwohlleber.acimreader.ui.sentenceAt
import kotlinx.coroutines.delay

/**
 * The page.
 *
 * It does not scroll and it does not swipe. A page holds exactly what the
 * viewport can show, measured by [ChapterPaginator] against this box, and it
 * changes by a button, a tap, or the voice crossing into the next one. Every
 * change is one state swap and one redraw — there is no animation to carry the
 * eye across, because on electronic paper there is no frame rate to animate at.
 *
 * **The browse/follow state machine of the phone build is deliberately absent.**
 * It existed to reconcile a Compose pager with the voice: a swipe and a
 * programmatic scroll reach the model looking identical, and the day that cost
 * is written up in `CLAUDE.md`. Without swipes there is no pager and no settle
 * to misread. Pagination travels *out* of the measured box as a description —
 * where each page begins — and never back in as an event.
 */
@Composable
fun ReadingScreen(model: ReaderModel, book: AcimBook, spec: BookSpec) {
    val p = paper()
    val sentenceId by model.reader.currentSentenceId.collectAsStateWithLifecycle()
    val viewSentenceId by model.viewSentenceId.collectAsStateWithLifecycle()
    val following by model.followingAudio.collectAsStateWithLifecycle()
    val fontSize by model.fontSize.collectAsStateWithLifecycle()
    val marker by model.marker.collectAsStateWithLifecycle()
    val pageStarts by model.pageStarts.collectAsStateWithLifecycle()

    val measurer = rememberTextMeasurer()
    val paginator = remember { ChapterPaginator() }
    val density = LocalDensity.current

    val viewChapterId = book.chapterId(ofSentence = viewSentenceId)
    val audioChapterId = book.chapterId(ofSentence = sentenceId)

    // The page the reader is on, derived from the layout the box published.
    // Pages are contiguous, so the page holding a sentence is the last one that
    // starts at or before it.
    val index = pageStarts.indexOfLast { it <= viewSentenceId }.coerceAtLeast(0)
    val pageCount = pageStarts.size.coerceAtLeast(1)

    val turnBack = {
        val target = pageStarts.getOrNull(index - 1)
            ?: book.chapter(viewChapterId - 1)?.firstSentenceId
        target?.let { model.browsed(it, stillOnTheVoice = false) }
        Unit
    }
    val turnOn = {
        val target = pageStarts.getOrNull(index + 1)
            ?: book.chapter(viewChapterId + 1)?.firstSentenceId
        target?.let { model.browsed(it, stillOnTheVoice = false) }
        Unit
    }
    val canTurnBack = index > 0 || viewChapterId > 0
    val canTurnOn = index < pageStarts.size - 1 || viewChapterId < book.chapters.size - 1

    // The volume rocker is the page turn on a device like this. Claimed only
    // while the page is the screen on show, so a list or a settings screen in
    // front of it keeps the keys for itself; see Keys.
    val volumeTurnsPages by model.volumeTurnsPages.collectAsStateWithLifecycle()
    OwnsKeys {
        when {
            !volumeTurnsPages -> false
            it in Keys.PAGE_BACK && canTurnBack -> { turnBack(); true }
            it in Keys.PAGE_ON && canTurnOn -> { turnOn(); true }
            // Claimed even at the ends of the book, or the volume would jump
            // at exactly the moment a page refused to turn.
            it in Keys.PAGE_BACK || it in Keys.PAGE_ON -> true
            else -> false
        }
    }

    Column(Modifier.fillMaxSize().background(p.paper)) {

        PageHeading(
            book = book,
            spec = spec,
            viewSentenceId = viewSentenceId,
            following = following,
            audioChapterId = audioChapterId,
            page = index + 1,
            pages = pageCount,
        )
        Rule(strong = true)

        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            // The gutter is reserved whatever the marker setting, so switching
            // the setting never re-breaks a line.
            val gutter = Measure.x(1.5f)
            val textWidth = maxWidth - Measure.margin * 2 - gutter - Measure.unit
            val widthPx = with(density) { textWidth.roundToPx() }
            val heightPx = with(density) { (maxHeight - Measure.unit * 2).roundToPx() }

            val style = PaperType.body(fontSize)
            val pages = remember(viewChapterId, widthPx, heightPx, fontSize) {
                paginator.pages(
                    viewChapterId, book, measurer, widthPx, heightPx, fontSize, style,
                )
            }
            LaunchedEffect(pages) {
                model.setPageStarts(pages.map { it.firstSentenceId })
            }

            pages.getOrNull(paginator.pageIndex(viewSentenceId, pages))?.let { page ->
                PageBody(
                    reader = model.reader,
                    model = model,
                    page = page,
                    style = style,
                    marker = marker,
                    gutter = gutter,
                    onTapSentence = model::tapped,
                )
            }

            // Two tall zones in the margins, beside the text column rather than
            // over it, so a tap meant for a sentence is not swallowed. The
            // visible page buttons are in the transport; these are for the thumb
            // already holding the device.
            PageEdges(canTurnBack, canTurnOn, turnBack, turnOn)
        }

        Rule(strong = true)
        Transport(model, canTurnBack, canTurnOn, turnBack, turnOn)
    }
}

/**
 * Chapter, page counter, and — only when they differ — where the voice went.
 *
 * The phone build puts "BROWSING" in the header. Here the page can only be away
 * from the voice because a button was pressed, so the line says where the voice
 * is rather than announcing a mode.
 */
@Composable
private fun PageHeading(
    book: AcimBook,
    spec: BookSpec,
    viewSentenceId: Int,
    following: Boolean,
    audioChapterId: Int,
    page: Int,
    pages: Int,
) {
    val p = paper()
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Measure.margin, vertical = Measure.unit),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            BasicText(
                book.heading(ofSentence = viewSentenceId).ifEmpty { spec.title },
                style = PaperType.title(16f).copy(color = p.ink),
                maxLines = 2,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(Measure.unit))
            BasicText(
                "$page/$pages",
                style = PaperType.mono.copy(color = p.ink),
                maxLines = 1,
            )
        }
        if (!following) {
            Spacer(Modifier.height(4.dp))
            BasicText(
                "Die Stimme ist bei " +
                    (book.chapter(audioChapterId)?.title?.takeIf { it.isNotEmpty() }
                        ?: "einer anderen Stelle"),
                style = PaperType.mono.copy(color = p.ink),
                maxLines = 1,
            )
        }
    }
}

/**
 * The text of one page, plus whichever marker is set.
 *
 * **This composable watches the reader itself** — the marker moves while
 * nothing else on the screen does, so collecting it here means only the page is
 * recomposed for it. On iOS the same thing done wrongly, through an object the
 * view did not observe, cost a working marker; `CLAUDE.md` has the story.
 */
@Composable
private fun PageBody(
    reader: AudioReader,
    model: ReaderModel,
    page: ChapterPaginator.Page,
    style: TextStyle,
    marker: Marker,
    gutter: Dp,
    onTapSentence: (Int) -> Unit,
) {
    val p = paper()
    val sentenceId by reader.currentSentenceId.collectAsStateWithLifecycle()
    val wordRange by model.wordRange.collectAsStateWithLifecycle()

    var layout by remember(page.text) { mutableStateOf<TextLayoutResult?>(null) }

    // Every redraw of the page is one partial refresh of the panel. Counted
    // here, where it actually happens, rather than at each of the three places
    // that can cause one.
    LaunchedEffect(page.index, sentenceId, wordRange, marker) {
        if (model.panel.countPartial()) {
            model.panel.beginFlash()
            delay(Panel.FLASH_MS)
            model.panel.endFlash()
        }
    }

    val marked = remember(page.text, sentenceId, wordRange, marker, p) {
        mark(page.text, sentenceId, wordRange, marker, p)
    }

    Row(
        Modifier
            .fillMaxSize()
            .padding(horizontal = Measure.margin, vertical = Measure.unit),
    ) {
        // The margin bar. Drawn beside the text, never over it: no letter is
        // rewritten when it moves, so what ghosting it leaves stays inside this
        // strip. If the flash turns out to be intrusive on this panel, this is
        // the marker to fall back to.
        Canvas(Modifier.width(gutter).fillMaxHeight()) {
            if (marker != Marker.MARGIN) return@Canvas
            val result = layout ?: return@Canvas
            val span = page.text.rangeOf(sentenceId) ?: return@Canvas
            val firstLine = result.getLineForOffset(span.first)
            val lastLine = result.getLineForOffset((span.last - 1).coerceAtLeast(span.first))
            val top = result.getLineTop(firstLine)
            val bottom = result.getLineBottom(lastLine)
            drawRect(
                color = p.ink,
                topLeft = Offset(0f, top),
                size = Size(size.width * 0.6f, (bottom - top).coerceAtLeast(2f)),
            )
        }
        Spacer(Modifier.width(Measure.unit))

        BasicText(
            text = marked,
            style = style.copy(color = p.ink),
            onTextLayout = { layout = it },
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(page.text) {
                    detectTapGestures { position ->
                        val result = layout ?: return@detectTapGestures
                        page.text.sentenceAt(result.getOffsetForPosition(position))
                            ?.let(onTapSentence)
                    }
                },
        )
    }
}

/**
 * Where the voice is, in two tones.
 *
 * The phone page says this with four strengths of grey and a translucent
 * orange. Three of those four are grey values and the fourth is colour, so none
 * of it ports. What is left is inversion and rule weight, which is what the
 * three settings use. The sentence coming *next* is simply not marked: there is
 * no third tone to mark it in, and marking two sentences at once would say both
 * were being read.
 */
private fun mark(
    source: AnnotatedString,
    currentSentenceId: Int,
    wordRange: IntRange?,
    marker: Marker,
    p: Paper,
): AnnotatedString {
    if (marker == Marker.NONE || marker == Marker.MARGIN) return source
    val span = source.rangeOf(currentSentenceId) ?: return source

    return buildAnnotatedString {
        append(source)
        when (marker) {
            Marker.SENTENCE ->
                // Reversed out, not tinted: with two tones there is nothing to
                // tint with. The metrics are untouched — a heavier cut would
                // re-break the line and make the paragraph twitch as the marker
                // travelled, which `CLAUDE.md` records as a rule.
                addStyle(
                    SpanStyle(color = p.paper, background = p.ink),
                    span.first,
                    span.last,
                )

            Marker.WORD -> {
                if (wordRange == null || wordRange.isEmpty()) return@buildAnnotatedString
                // Word offsets count from the start of the sentence, which is
                // not the start of this page: a sentence running over a page
                // break continues here mid-way. Clamped into the part that *is*
                // on this page rather than dropped, or there would be no marker
                // at all on exactly those pages.
                val lower = (span.first + wordRange.first)
                    .coerceIn(span.first, (span.last - 1).coerceAtLeast(span.first))
                val upper = maxOf(span.first + wordRange.last + 1, lower + 1)
                    .coerceAtMost(span.last)
                if (upper > lower) {
                    addStyle(SpanStyle(textDecoration = TextDecoration.Underline), lower, upper)
                }
            }

            else -> Unit
        }
    }
}

/** The character range one sentence occupies on this page, if it is on it. */
private fun AnnotatedString.rangeOf(sentenceId: Int): IntRange? {
    var start = -1
    var end = -1
    for (annotation in getStringAnnotations(SENTENCE_TAG, 0, length)) {
        if (annotation.item.toIntOrNull() != sentenceId) continue
        start = if (start < 0) annotation.start else minOf(start, annotation.start)
        end = maxOf(end, annotation.end)
    }
    return if (start < 0) null else start..end
}

@Composable
private fun BoxWithConstraintsScope.PageEdges(
    canTurnBack: Boolean,
    canTurnOn: Boolean,
    turnBack: () -> Unit,
    turnOn: () -> Unit,
) {
    Box(
        Modifier
            .align(Alignment.CenterStart)
            .width(Measure.margin)
            .fillMaxHeight()
            .tap(canTurnBack, "Eine Seite zurück", turnBack)
    )
    Box(
        Modifier
            .align(Alignment.CenterEnd)
            .width(Measure.margin)
            .fillMaxHeight()
            .tap(canTurnOn, "Eine Seite weiter", turnOn)
    )
}

/** Play, page, contents, settings. Nothing hidden behind a gesture. */
@Composable
private fun Transport(
    model: ReaderModel,
    canTurnBack: Boolean,
    canTurnOn: Boolean,
    turnBack: () -> Unit,
    turnOn: () -> Unit,
) {
    val playing by model.reader.isPlaying.collectAsStateWithLifecycle()
    val preparing by model.reader.isPreparing.collectAsStateWithLifecycle()
    val loadingModel by model.reader.isLoadingModel.collectAsStateWithLifecycle()
    val progress by model.reader.loadProgress.collectAsStateWithLifecycle()
    val error by model.reader.engineError.collectAsStateWithLifecycle()
    val following by model.followingAudio.collectAsStateWithLifecycle()
    val p = paper()

    Column(Modifier.fillMaxWidth().padding(Measure.unit)) {
        // Waiting is said in words and a number, never with a spinner: a
        // rotating thing on electronic paper is one partial refresh per frame.
        val note = when {
            error != null -> error
            loadingModel -> "Stimme wird geladen … ${(progress * 100).toInt()} %"
            preparing -> "Satz wird erzeugt …"
            else -> null
        }
        if (note != null) {
            BasicText(
                note,
                style = PaperType.mono.copy(color = p.ink),
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                maxLines = 2,
            )
        }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Measure.unit),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PaperGlyphButton(
                if (playing) Glyph.PAUSE else Glyph.PLAY,
                if (playing) "Anhalten" else "Vorlesen",
                filled = !playing,
            ) { if (playing) model.pressedPause() else model.pressedPlay() }

            PaperGlyphButton(Glyph.PREVIOUS, "Eine Seite zurück", enabled = canTurnBack) {
                turnBack()
            }
            PaperGlyphButton(Glyph.NEXT, "Eine Seite weiter", enabled = canTurnOn) {
                turnOn()
            }

            Spacer(Modifier.weight(1f))

            PaperGlyphButton(Glyph.CONTENTS, "Inhalt") { model.go(Screen.CONTENTS) }
            PaperGlyphButton(Glyph.SETTINGS, "Einstellungen") { model.go(Screen.SETTINGS) }
        }
        if (!following) {
            Spacer(Modifier.height(Measure.unit))
            PaperButton("Zurück zur Stimme", Modifier.fillMaxWidth()) { model.returnToAudio() }
        }
    }
}
