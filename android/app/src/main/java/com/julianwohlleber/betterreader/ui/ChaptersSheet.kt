package com.julianwohlleber.betterreader.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.julianwohlleber.betterreader.data.ParsedBook
import com.julianwohlleber.betterreader.data.Shelf

/**
 * The chapter browser.
 *
 * A chapter opens to show its sub-chapters, because a long book is cited by
 * both — "3.III" is a place, "chapter 3" is only half of one. Picking either
 * moves the audio there, which is the same thing a tap in the running text
 * does.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChaptersSheet(
    book: ParsedBook,
    startChapterId: Int,
    onPick: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val t = theme()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var openChapter by remember { mutableIntStateOf(startChapterId) }
    val listState = rememberLazyListState()

    // Open where the reader already is, rather than at the top of the book.
    LaunchedEffect(Unit) {
        val index = book.chapters.indexOfFirst { it.id == startChapterId }
        if (index > 0) listState.scrollToItem(index)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = t.paper,
        dragHandle = null,
    ) {
        Column(Modifier.fillMaxWidth()) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .hairline(t, top = false)
                    .padding(horizontal = Grid.margin)
                    .padding(top = Grid.x(3f), bottom = Grid.x(2f)),
            ) {
                PanelLabel("Contents")
                Spacer(Modifier.height(Grid.unit))
                BasicText(Shelf.first.title, style = RamsType.bold(22f).copy(color = t.ink))
            }

            LazyColumn(state = listState, modifier = Modifier.fillMaxWidth()) {
                items(book.chapters.size, key = { book.chapters[it].id }) { index ->
                    val chapter = book.chapters[index]
                    val sections = book.sections(chapter.id)
                    val isOpen = chapter.id == openChapter

                    PanelRow(
                        selected = isOpen,
                        onClick = {
                            // One tap opens it; a second, on an open chapter,
                            // goes to its first sentence. A chapter with no
                            // sub-chapters goes straight there.
                            if (!isOpen && sections.size > 1) openChapter = chapter.id
                            else onPick(chapter.firstSentenceId)
                        },
                    ) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = Grid.margin)
                                .padding(vertical = Grid.x(1.75f)),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            BasicText(
                                text = if (chapter.number > 0) "${chapter.number}" else "—",
                                style = RamsType.medium(13f).copy(color = t.label),
                                modifier = Modifier.width(Grid.x(4f)),
                            )
                            BasicText(
                                text = chapter.title,
                                style = RamsType.body(16f).copy(
                                    color = if (isOpen) t.ink else t.inkMuted
                                ),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (isOpen) {
                                Spacer(Modifier.width(Grid.unit))
                                Box(Modifier.size(Grid.x(2f), 2.dp).background(t.accent))
                            }
                        }
                    }

                    if (isOpen && sections.size > 1) {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .background(t.surface)
                                .padding(bottom = Grid.unit),
                            verticalArrangement = Arrangement.spacedBy(0.dp),
                        ) {
                            for (section in sections) {
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .tappable { onPick(section.firstSentenceId) }
                                        .padding(start = Grid.x(7f), end = Grid.margin)
                                        .padding(vertical = Grid.x(1.25f)),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    BasicText(
                                        text = section.roman.ifEmpty { "·" },
                                        style = RamsType.medium(12f).copy(color = t.accent),
                                        modifier = Modifier.width(Grid.x(4f)),
                                    )
                                    BasicText(
                                        text = section.title.ifEmpty { "Opening" },
                                        style = RamsType.body(14f).copy(color = t.inkNext),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
                item { Spacer(Modifier.height(Grid.x(4f))) }
            }
        }
    }
}
