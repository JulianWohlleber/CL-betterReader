package com.julianwohlleber.betterreader.eink.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.julianwohlleber.betterreader.data.ParsedBook
import com.julianwohlleber.betterreader.eink.ReaderModel

/**
 * The chapters, as a plain list.
 *
 * It scrolls — a list of 32 chapters cannot be paginated into a screen — but
 * without inertia and without an overscroll glow, so it stops where the finger
 * stops. The chapter the voice is in carries a filled mark; "current" is the
 * one thing that has to be visible at a glance, and inversion is what says it.
 */
@Composable
fun ContentsScreen(model: ReaderModel, book: ParsedBook) {
    val p = paper()
    val sentenceId by model.reader.currentSentenceId.collectAsStateWithLifecycle()
    val here = book.chapterId(ofSentence = sentenceId)
    val state = rememberLazyListState()

    // Opened at the chapter being read, not at the top: on a 600 dp screen the
    // alternative is scrolling past thirty chapters to find where you are.
    LaunchedEffect(here) { state.scrollToItem(here.coerceAtLeast(0)) }

    Column(Modifier.fillMaxSize().background(p.paper)) {
        ScreenHeading("Inhalt", onBack = { model.back() })
        Rule(strong = true)
        LazyColumn(Modifier.weight(1f), state = state, flingBehavior = NoFling) {
            items(book.chapters.size) { index ->
                val chapter = book.chapters[index]
                val sections = book.sections(ofChapter = chapter.id)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(if (index == here) p.ink else p.paper)
                        .tap(label = chapter.title) { model.jump(chapter.firstSentenceId) }
                        .padding(horizontal = Measure.margin, vertical = Measure.x(1.75f)),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val fg = if (index == here) p.paper else p.ink
                    BasicText(
                        if (chapter.number > 0) "${chapter.number}" else "—",
                        style = PaperType.mono.copy(color = fg),
                        modifier = Modifier.width(32.dp),
                    )
                    Column(Modifier.weight(1f)) {
                        BasicText(
                            chapter.title.ifEmpty { "Ohne Titel" },
                            style = PaperType.title(17f).copy(color = fg),
                            maxLines = 2,
                        )
                        if (sections.size > 1) {
                            Spacer(Modifier.height(2.dp))
                            BasicText(
                                "${sections.size} Abschnitte",
                                style = PaperType.mono.copy(color = fg),
                                maxLines = 1,
                            )
                        }
                    }
                }
                Rule()
            }
        }
    }
}

/** One heading, one way back. Used by every screen that is not the page. */
@Composable
fun ScreenHeading(title: String, onBack: () -> Unit) {
    val p = paper()
    Row(
        Modifier
            .fillMaxWidth()
            // More above than below: with the system status bar hidden this
            // row is the top edge of the device, and a 48 dp target flush
            // against a bezel is hard to hit.
            .padding(start = Measure.unit, end = Measure.unit, top = Measure.x(2f), bottom = Measure.unit),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PaperGlyphButton(Glyph.BACK, "Zurück", onClick = onBack)
        Spacer(Modifier.width(Measure.x(1.5f)))
        BasicText(title, style = PaperType.title(20f).copy(color = p.ink), maxLines = 1)
    }
}
