package com.julianwohlleber.betterreader.eink.ui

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
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.julianwohlleber.betterreader.audio.AudioReader
import com.julianwohlleber.betterreader.data.ParsedBook
import com.julianwohlleber.betterreader.data.BookSpec
import com.julianwohlleber.betterreader.data.Kind
import com.julianwohlleber.betterreader.eink.Keys
import com.julianwohlleber.betterreader.eink.ReaderModel
import com.julianwohlleber.betterreader.eink.Screen
import com.julianwohlleber.betterreader.ui.ChapterPaginator
import com.julianwohlleber.betterreader.ui.SENTENCE_TAG
import com.julianwohlleber.betterreader.ui.sentenceAt

/**
 * The page.
 *
 * It does not scroll and it does not swipe. A page holds exactly what the
 * viewport can show, measured by [ChapterPaginator] against this box, and it
 * changes by a button, a tap, or the voice crossing into the next one. Every
 * change is one state swap and one redraw — there is no animation to carry the
 * eye across, because on electronic paper there is no frame rate to animate at.
 *
 * **All of the chrome is one line, 48 dp tall, and it is at the foot.** This
 * panel is 601 × 361 dp — a page holds twelve lines of type at 21 pt, so a
 * transport bar of the kind the phone build carries was costing a fifth of the
 * book. One line holds all of it, at the bottom where a thumb already is, and
 * everything rarer is on [MenuPanel], which lies over the foot of the page.
 *
 * **"Nur lesen" is the other way of using this app**, not a tidier version of
 * the first. It stops the voice, takes the controls, the progress rule and the
 * marker away, and leaves the book and the folio. Nothing on the page then
 * moves at all until a page is turned — which is the one state electronic
 * paper was built for. Knowing where you are in a chapter is not chrome, so
 * the folio stays.
 *
 * **Nothing on this screen changes size.** Not the status line when the voice
 * is loading, not when the page is away from the voice, not when a sentence is
 * being made. Every one of those used to add or remove a line, and on
 * electronic paper a text box that changes height re-breaks and rewrites the
 * whole page. Each of them now writes into a slot that is always there.
 *
 * **The browse/follow state machine of the phone build is deliberately absent.**
 * It existed to reconcile a Compose pager with the voice: a swipe and a
 * programmatic scroll reach the model looking identical, and the day that cost
 * is written up in `CLAUDE.md`. Without swipes there is no pager and no settle
 * to misread. Pagination travels *out* of the measured box as a description —
 * where each page begins — and never back in as an event.
 */
@Composable
fun ReadingScreen(model: ReaderModel, book: ParsedBook, spec: BookSpec) {
    val p = paper()
    val sentenceId by model.reader.currentSentenceId.collectAsStateWithLifecycle()
    val viewSentenceId by model.viewSentenceId.collectAsStateWithLifecycle()
    val following by model.followingAudio.collectAsStateWithLifecycle()
    val fontSize by model.fontSize.collectAsStateWithLifecycle()
    val minimized by model.minimized.collectAsStateWithLifecycle()
    val menuOpen by model.menuOpen.collectAsStateWithLifecycle()
    val spans by model.pageSpans.collectAsStateWithLifecycle()

    val measurer = rememberTextMeasurer()
    val paginator = remember { ChapterPaginator() }
    val density = LocalDensity.current

    val viewChapterId = book.chapterId(ofSentence = viewSentenceId)
    val audioChapterId = book.chapterId(ofSentence = sentenceId)

    /**
     * The page a sentence is read on: the first page that still holds it.
     *
     * One rule, used by the counter, by the page buttons and by the box that
     * draws the text. They used to have one each — "the last page starting at
     * or before it" against "the first page ending at or after it" — which
     * agree about every sentence except one that spans a page break, and
     * disagree about exactly the sentence a page turn lands on. The counter
     * moved and the text stood still.
     */
    fun pageOf(sentence: Int): Int =
        spans.indexOfFirst { sentence <= it.last }.let { if (it < 0) spans.size - 1 else it }
            .coerceAtLeast(0)

    val index = pageOf(viewSentenceId)
    val pageCount = spans.size.coerceAtLeast(1)

    /**
     * A sentence that lands on page [t] under that rule.
     *
     * Its first sentence, unless that one is shared with the page before —
     * then the page cannot be named by where it begins, and its last sentence
     * names it instead.
     */
    fun anchorOf(t: Int): Int? {
        val span = spans.getOrNull(t) ?: return null
        return if (pageOf(span.first) == t) span.first else span.last
    }

    // Turning back onto the page the voice is on resumes following, rather
    // than leaving the reader on a page that looks right and has quietly
    // stopped moving. Nobody should have to press a second control to undo a
    // page turn.
    val turnBack = {
        val target = anchorOf(index - 1) ?: book.chapter(viewChapterId - 1)?.firstSentenceId
        target?.let { model.browsed(it, stillOnTheVoice = pageOf(it) == pageOf(sentenceId)) }
        Unit
    }
    val turnOn = {
        val target = anchorOf(index + 1) ?: book.chapter(viewChapterId + 1)?.firstSentenceId
        target?.let { model.browsed(it, stillOnTheVoice = pageOf(it) == pageOf(sentenceId)) }
        Unit
    }
    val canTurnBack = index > 0 || viewChapterId > 0
    val canTurnOn = index < spans.size - 1 || viewChapterId < book.chapters.size - 1

    // The volume rocker is the page turn on a device like this. Claimed only
    // while the page is the screen on show, so a list or a settings screen in
    // front of it keeps the keys for itself; see Keys.
    val volumeTurnsPages by model.volumeTurnsPages.collectAsStateWithLifecycle()
    OwnsKeys(enabled = !menuOpen) {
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


        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            // The gutter is reserved whatever the marker setting, so switching
            // the setting never re-breaks a line.
            val gutter = Measure.x(1.5f)
            val textWidth = maxWidth - Measure.margin * 2 - gutter - Measure.unit
            val widthPx = with(density) { textWidth.roundToPx() }
            // Two dp of slack below the last line. Without it a line whose
            // descender just fits the measurement gets clipped by the box that
            // draws it, and every page ends in half a row of type.
            val heightPx = with(density) { (maxHeight - Measure.unit * 2 - 2.dp).roundToPx() }

            // A book that was sent is an EPUB like an article, with headings that
            // only this layout knows how to set.
            if (spec.file != null) {
                ArticlePages(
                    model = model,
                    book = book,
                    chapterId = viewChapterId,
                    language = spec.language,
                    fontSize = fontSize,
                    sentence = viewSentenceId,
                    showMarker = !minimized,
                    onTapSentence = if (minimized) { { model.setMinimized(false) } } else model::tapped,
                )
                PageEdges(canTurnBack, canTurnOn, turnBack, turnOn)
                return@BoxWithConstraints
            }

            val style = PaperType.body(fontSize)
            val pages = remember(viewChapterId, widthPx, heightPx, fontSize) {
                paginator.pages(
                    viewChapterId, book, measurer, widthPx, heightPx, fontSize, style,
                )
            }
            LaunchedEffect(pages) {
                model.setPageSpans(pages.map { it.firstSentenceId..it.lastSentenceId })
            }

            // Before the description has travelled out — the first frame of a
            // chapter — the paginator answers for itself; it holds the same
            // rule.
            val shown = if (spans.size == pages.size) index
            else paginator.pageIndex(viewSentenceId, pages)

            pages.getOrNull(shown)?.let { page ->
                PageBody(
                    reader = model.reader,
                    model = model,
                    page = page,
                    style = style,
                    gutter = gutter,
                    // Nothing of the voice shows in reading mode, marker
                    // included. The gutter stays reserved, so switching modes
                    // never re-breaks a line.
                    showMarker = !minimized,
                    // Minimized, the page is the only thing on the screen and
                    // a tap has to be able to bring the controls back — so it
                    // does that instead of moving the voice.
                    onTapSentence = if (minimized) {
                        { model.setMinimized(false) }
                    } else {
                        model::tapped
                    },
                )
            }

            // Two tall zones in the margins, beside the text column rather
            // than over it, so a tap meant for a sentence is not swallowed.
            // With the transport gone these and the volume rocker are the page
            // turn; the menu names both, because an invisible target that
            // nobody is told about is not a control.
            PageEdges(canTurnBack, canTurnOn, turnBack, turnOn)
        }

        // The boundary between book and controls says how far into the
        // chapter the page is, in two stroke weights. It is the rule that had
        // to be drawn anyway, so the progress costs no element and no refresh.
        // Reading mode has no controls to be bounded from, and a bar creeping
        // across the foot is the sort of thing that mode exists to remove.
        if (!minimized) ProgressRule((index + 1).toFloat() / pageCount)

        if (minimized) Folio(index + 1, pageCount)
        else StatusLine(
            model = model,
            menuOpen = menuOpen,
            title = book.heading(ofSentence = viewSentenceId).ifEmpty { spec.title },
            following = following,
            page = index + 1,
            pages = pageCount,
        )
    }

    if (menuOpen) MenuPanel(model)
}

/**
 * Where you are, and nothing else — what is left of the foot in "Nur lesen".
 *
 * The page number is not chrome. Knowing how far into a chapter you are is
 * part of reading a book, so "Nur lesen" takes the controls and leaves the
 * folio and the rule above it.
 */
@Composable
private fun Folio(page: Int, pages: Int) {
    val p = paper()
    Box(
        Modifier.fillMaxWidth().height(Measure.x(3f)),
        contentAlignment = Alignment.Center,
    ) {
        BasicText("$page/$pages", style = PaperType.mono.copy(color = p.ink), maxLines = 1)
    }
}

/**
 * Chapter, state, page counter, play, menu — one line, fixed height.
 *
 * Every slot in it is always present. The counter slot carries the page while
 * there is nothing to say and the state of the engine while there is ("lädt
 * 40 %", "erzeugt", "Fehler"), because a note that appears and disappears
 * would move the text under it. The return-to-voice glyph is drawn only when
 * the page is away from the voice, but its width is reserved either way.
 */
@Composable
private fun StatusLine(
    model: ReaderModel,
    menuOpen: Boolean,
    title: String,
    following: Boolean,
    page: Int,
    pages: Int,
) {
    val p = paper()
    val playing by model.reader.isPlaying.collectAsStateWithLifecycle()
    val preparing by model.reader.isPreparing.collectAsStateWithLifecycle()
    val loading by model.reader.isLoadingModel.collectAsStateWithLifecycle()
    val progress by model.reader.loadProgress.collectAsStateWithLifecycle()
    val error by model.reader.engineError.collectAsStateWithLifecycle()

    val state = when {
        error != null -> "Fehler"
        loading -> "lädt ${(progress * 100).toInt()} %"
        preparing -> "erzeugt"
        else -> "$page/$pages"
    }

    Row(
        Modifier.fillMaxWidth().height(Measure.foot).padding(bottom = Measure.unit),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Where the page is, and — when it is away from the voice — the way
        // back. The glyph sits inside the title's own slot, which is the one
        // part of this line that is allowed to be any width: it can appear
        // without moving anything to the right of it.
        Row(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .tap(!following, "Zurück zur Stimme") { model.returnToAudio() },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Spacer(Modifier.width(Measure.margin))
            if (!following) {
                PaperGlyph(Glyph.VOICE, tint = p.ink, size = 18.dp)
                Spacer(Modifier.width(6.dp))
            }
            BasicText(
                title,
                style = PaperType.title(15f).copy(color = p.ink),
                maxLines = 1,
            )
        }
        Spacer(Modifier.width(Measure.unit))

        BasicText(
            state,
            style = PaperType.mono.copy(color = p.ink),
            maxLines = 1,
        )
        Spacer(Modifier.width(Measure.unit))

        // Reading without the line is a thing someone does several times in a
        // sitting, so it is a button and not a trip through the menu. The menu
        // still names it, for anyone who meets the app there first.
        PaperGlyphTap(Glyph.HIDE, "Nur lesen", size = 20.dp) { model.setMinimized(true) }

        PaperGlyphTap(
            if (playing) Glyph.PAUSE else Glyph.PLAY,
            if (playing) "Anhalten" else "Vorlesen",
        ) { if (playing) model.pressedPause() else model.pressedPlay() }

        // A toggle, because the panel leaves this line showing on purpose:
        // the hand that opened the menu reaches for the same place to shut it.
        PaperGlyphTap(Glyph.MENU, "Menü") { model.setMenuOpen(!menuOpen) }
    }
}

/**
 * The text of one page, and the bar beside the sentence being read.
 *
 * **There is one marker and it is not a setting.** Inverting the sentence and
 * underlining the word were both built and both offered; the inverted sentence
 * reads as "selected" over a long period, the word underline moves several
 * times a second, and neither is worth a choice on a panel where every change
 * is a refresh. The bar in the gutter rewrites no letter at all, so it is
 * simply what the reader does.
 *
 * **This composable watches the reader itself** — the bar moves while nothing
 * else on the screen does, so collecting it here means only the page is
 * recomposed for it. On iOS the same thing done wrongly, through an object the
 * view did not observe, cost a working marker; `CLAUDE.md` has the story.
 */
@Composable
private fun PageBody(
    reader: AudioReader,
    model: ReaderModel,
    page: ChapterPaginator.Page,
    style: TextStyle,
    gutter: Dp,
    showMarker: Boolean,
    onTapSentence: (Int) -> Unit,
) {
    val p = paper()
    val sentenceId by reader.currentSentenceId.collectAsStateWithLifecycle()

    var layout by remember(page.text) { mutableStateOf<TextLayoutResult?>(null) }

    // Every redraw of the page is one partial refresh of the panel. Counted
    // here, where it actually happens, rather than at each of the three places
    // that can cause one.
    LaunchedEffect(page.index, if (showMarker) sentenceId else -1) {
        model.panel.noteRedraw()
    }

    Row(
        Modifier
            .fillMaxSize()
            .padding(horizontal = Measure.margin, vertical = Measure.unit),
    ) {
        // Drawn beside the text, never over it: no letter is rewritten when it
        // moves, so what ghosting it leaves stays inside this strip.
        Canvas(Modifier.width(gutter).fillMaxHeight()) {
            if (!showMarker) return@Canvas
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
            text = page.text,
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

/** The character range one sentence occupies on this page, if it is on it. */
internal fun AnnotatedString.rangeOf(sentenceId: Int): IntRange? {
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
            .width(Measure.edge)
            .fillMaxHeight()
            .tap(canTurnBack, "Eine Seite zurück", turnBack)
    )
    Box(
        Modifier
            .align(Alignment.CenterEnd)
            .width(Measure.edge)
            .fillMaxHeight()
            .tap(canTurnOn, "Eine Seite weiter", turnOn)
    )
}
