package com.julianwohlleber.betterreader.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.drop
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.julianwohlleber.betterreader.ReaderViewModel
import com.julianwohlleber.betterreader.data.ParsedBook
import com.julianwohlleber.betterreader.data.Chapter

/**
 * The reading screen.
 *
 * One line of heading, the page, and a control strip. Nothing else: no contents
 * button (the heading opens the chapters), no sentence counter (the marks in
 * the strip say where you are), no title block. Pressing play is what brings
 * you back to the voice, so there is no "back" control either.
 */
@Composable
fun ReaderScreen(
    model: ReaderViewModel,
    book: ParsedBook,
    fontSize: Float,
    onFontSize: (Float) -> Unit,
) {
    val t = theme()
    val reader = model.reader
    val viewSentenceId by model.viewSentenceId.collectAsStateWithLifecycle()
    val following by model.followingAudio.collectAsStateWithLifecycle()
    val audioSentenceId by reader.currentSentenceId.collectAsStateWithLifecycle()
    val isPlaying by reader.isPlaying.collectAsStateWithLifecycle()
    val isPreparing by reader.isPreparing.collectAsStateWithLifecycle()
    val isLoadingModel by reader.isLoadingModel.collectAsStateWithLifecycle()

    var showChapters by remember { mutableStateOf(false) }
    var showVoices by remember { mutableStateOf(false) }
    // Pages are measured against the real viewport inside the box below; the
    // control strip is outside it, so the count is lifted up to here.
    var pageCounter by remember { mutableStateOf(0 to 1) }

    val paginator = remember { ChapterPaginator() }
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current

    val viewChapterId = book.chapterId(viewSentenceId)

    Column(Modifier.fillMaxSize().background(t.paper)) {

        Header(
            heading = book.heading(viewSentenceId),
            browsing = !following,
            audioHeading = if (following) null else book.heading(audioSentenceId),
            onChapters = { showChapters = true },
            onVoices = { showVoices = true },
            onReturn = { model.returnToAudio() },
        )

        BoxWithConstraints(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(horizontal = Grid.margin)
                .padding(top = Grid.x(2f)),
        ) {
            val widthPx = with(density) { maxWidth.roundToPx() }
            val heightPx = with(density) { maxHeight.roundToPx() }

            val pages = remember(viewChapterId, widthPx, heightPx, fontSize) {
                paginator.pages(
                    viewChapterId, book, measurer, widthPx, heightPx, fontSize,
                    style = RamsType.body(fontSize),
                )
            }
            val nextChapter = book.chapter(viewChapterId + 1)
            val total = (pages.size + if (nextChapter != null) 1 else 0).coerceAtLeast(1)
            val wanted = paginator.pageIndex(viewSentenceId, pages)

            val pagerState = rememberPagerState(
                initialPage = wanted.coerceIn(0, total - 1),
                pageCount = { total },
            )

            // The counter says which page is in front of you, so it reads the
            // pager and not the view position. The view position only catches
            // up once a settle has been reported back to the model, so a number
            // derived from it stood a page behind the paper in your hands.
            LaunchedEffect(pagerState, pages) {
                snapshotFlow { pagerState.currentPage }.collect { index ->
                    pageCounter = index to pages.size.coerceAtLeast(1)
                }
            }

            // The view position moved on its own — a tap, or the voice crossing
            // a page break while the reader is following it.
            //
            // Only while following, and never mid-drag. The voice turning a
            // page underneath a finger that is already moving the page yanks
            // it back, which is why a first swipe away from the voice used to
            // travel one page instead of three.
            LaunchedEffect(wanted, total, following) {
                if (!following || pagerState.isScrollInProgress) return@LaunchedEffect
                if (wanted in 0 until total && pagerState.currentPage != wanted) {
                    pagerState.scrollToPage(wanted)
                }
            }

            // The finger moved the page. This never touches the audio: it only
            // says where the eye is, and whether the voice is still on screen.
            //
            // A programmatic scroll settles here too — the view following the
            // voice over a page break is one — and reporting that back as a
            // browse is what made the position thrash: the view would be moved
            // to the page's first sentence and dropped out of following, a
            // scroll nobody asked for undoing the one that had just happened.
            // So a settled page that is already the page the view position
            // implies is not a browse, and is ignored.
            // `drop(1)`, because the first value here is not a movement but the
            // state as it already stands. After a chapter change that value is
            // the *old* chapter's page index, which no longer means anything —
            // and reporting it as a browse was what broke pressing play: the
            // view was moved to the voice, the stale index arrived, the model
            // was told the reader had browsed away, and following was switched
            // off again before the pager had even been synced.
            LaunchedEffect(pagerState, pages) {
                snapshotFlow { pagerState.settledPage }.drop(1).collect { index ->
                    val page = pages.getOrNull(index) ?: return@collect
                    val here = model.viewSentenceId.value
                    if (index == paginator.pageIndex(here, pages)) return@collect
                    model.browsed(
                        toSentence = page.firstSentenceId,
                        holdsAudio = reader.currentSentenceId.value in
                            page.firstSentenceId..page.lastSentenceId,
                    )
                }
            }

            HorizontalPager(state = pagerState, modifier = Modifier.fillMaxSize()) { index ->
                val page = pages.getOrNull(index)
                if (page != null) {
                    MarkedPage(
                        reader = reader,
                        page = page,
                        fontSize = fontSize,
                        onTapSentence = { model.tapped(it) },
                        modifier = Modifier.fillMaxSize(),
                    )
                } else if (nextChapter != null) {
                    ChapterTurn(nextChapter) { model.jump(nextChapter.firstSentenceId) }
                }
            }
        }

        ControlStrip(
            pageIndex = pageCounter.first,
            pageCount = pageCounter.second,
            book = book,
            viewSentenceId = viewSentenceId,
            isPlaying = isPlaying,
            isWaiting = isPreparing || isLoadingModel,
            onPlayPause = { if (isPlaying) model.pressedPause() else model.pressedPlay() },
        )
    }

    if (showChapters) {
        ChaptersSheet(
            book = book,
            startChapterId = viewChapterId,
            onPick = { model.jump(it); showChapters = false },
            onDismiss = { showChapters = false },
        )
    }
    if (showVoices) {
        VoiceSheet(
            reader = reader,
            fontSize = fontSize,
            onFontSize = onFontSize,
            onDismiss = { showVoices = false },
        )
    }
}

@Composable
private fun Header(
    heading: String,
    browsing: Boolean,
    audioHeading: String?,
    onChapters: () -> Unit,
    onVoices: () -> Unit,
    onReturn: () -> Unit,
) {
    val t = theme()
    Column(
        Modifier
            .fillMaxWidth()
            .height(Grid.x(9f))
            .hairline(t, top = false)
            .padding(horizontal = Grid.margin)
            .padding(top = Grid.unit),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            // The way into the chapters. A bare text label owns only its
            // glyphs: a tap a few points high, low or past the last letter
            // falls through and nothing happens. So the control carries a name,
            // a mark that says it opens, and a box big enough to hit.
            Column(
                Modifier
                    .weight(1f)
                    .tappable(onChapters)
                    .padding(top = Grid.unit, bottom = Grid.unit, end = Grid.unit),
            ) {
                PanelLabel(if (browsing) "Browsing" else "Chapters")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BasicText(
                        text = heading,
                        style = RamsType.medium(16f).copy(color = t.ink),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Spacer(Modifier.width(Grid.unit))
                    DisclosureMark()
                }
            }

            Column(
                Modifier
                    .tappable(onVoices)
                    .padding(top = Grid.unit, bottom = Grid.unit, start = Grid.x(2f)),
                horizontalAlignment = Alignment.End,
            ) {
                PanelLabel("Voice")
            }
        }

        // While you browse away from the voice, the rule turns into a line that
        // says where the voice still is, and tapping it goes back.
        if (browsing && audioHeading != null) {
            Row(
                Modifier.tappable(onReturn).padding(top = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(Grid.x(4f), 2.dp).background(t.accent))
                Spacer(Modifier.width(Grid.unit))
                BasicText(
                    text = "The voice is at $audioHeading",
                    style = RamsType.panel.copy(color = t.accent),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        } else {
            Box(Modifier.size(Grid.x(4f), 2.dp).background(t.accent))
        }
    }
}

/** The card shown after a chapter's last page: turning it starts the next one. */
@Composable
private fun ChapterTurn(next: Chapter, onOpen: () -> Unit) {
    val t = theme()
    Column(
        Modifier.fillMaxSize().tappable(onOpen),
        verticalArrangement = Arrangement.Center,
    ) {
        PanelLabel(
            if (next.number > 0) "${next.part.displayName} · Chapter ${next.number}"
            else next.part.displayName
        )
        Spacer(Modifier.height(Grid.unit))
        BasicText(text = next.title, style = RamsType.bold(28f).copy(color = t.ink))
        Spacer(Modifier.height(Grid.x(2f)))
        Box(Modifier.size(Grid.x(5f), 2.dp).background(t.accent))
    }
}

@Composable
private fun ControlStrip(
    pageIndex: Int,
    pageCount: Int,
    book: ParsedBook,
    viewSentenceId: Int,
    isPlaying: Boolean,
    isWaiting: Boolean,
    onPlayPause: () -> Unit,
) {
    val t = theme()
    val (sectionIndex, sectionCount) = book.sectionPosition(viewSentenceId)
    val (chapterIndex, chapterCount) = book.chapterPosition(book.chapterId(viewSentenceId))

    Row(Modifier.fillMaxWidth().height(Grid.x(9f)).hairline(t, top = true)) {
        Column(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .background(t.surface)
                .padding(horizontal = Grid.margin),
            verticalArrangement = Arrangement.Center,
        ) {
            PanelLabel("Page ${(pageIndex + 1).coerceAtMost(pageCount)} of $pageCount")
            Spacer(Modifier.height(Grid.x(1.25f)))

            // One mark per sub-chapter, filled up to where you are.
            Row {
                repeat(sectionCount) { index ->
                    Box(
                        Modifier
                            .padding(end = Grid.x(0.75f))
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(if (index <= sectionIndex) t.ink else t.hairline)
                    )
                }
            }
            Spacer(Modifier.height(Grid.x(1.25f)))

            // And where this chapter sits in the whole book.
            Box(Modifier.fillMaxWidth().height(2.dp).background(t.hairline)) {
                Box(
                    Modifier
                        .fillMaxWidth((chapterIndex + 1).toFloat() / chapterCount)
                        .height(2.dp)
                        .background(t.ink)
                )
            }
        }

        // Orange invites the press; while the voice actually speaks, the block
        // goes quiet and black, and the orange belongs to the words.
        Box(
            Modifier
                .width(Grid.x(10f))
                .fillMaxHeight()
                .background(if (isPlaying) t.ink else t.accent)
                .tappable(onPlayPause),
            contentAlignment = Alignment.Center,
        ) {
            TransportMark(isPlaying = isPlaying, isWaiting = isWaiting, tint = t.paper)
        }
    }
}
