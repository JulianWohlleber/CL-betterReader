package com.julianwohlleber.betterreader.ui

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.julianwohlleber.betterreader.audio.AudioReader

/**
 * One page, drawn once and never scrolled.
 *
 * The page was measured by [ChapterPaginator] to fit this exact box, so the
 * text ends where the page ends.
 *
 * **This composable watches the reader itself.** The word marker moves several
 * times a second; collecting it here means only the page is recomposed for it,
 * not the screen around it. On iOS the equivalent mistake cost a working
 * marker: a comment claimed the page view observed the reader directly for the
 * word range, and it did not — it read the value through an object it was not
 * observing, so the marker reached the screen only when some *other* value
 * happened to change. It appeared, correctly placed, the moment you pressed
 * pause, and was missing while the voice ran.
 */
@Composable
fun MarkedPage(
    reader: AudioReader,
    page: ChapterPaginator.Page,
    fontSize: Float,
    onTapSentence: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val sentenceId by reader.currentSentenceId.collectAsStateWithLifecycle()
    val wordRange by reader.currentWordRange.collectAsStateWithLifecycle()
    val t = theme()

    val coloured = remember(page.text, sentenceId, wordRange, t.isDark) {
        colour(page.text, sentenceId, wordRange, t)
    }

    // The layout of what is drawn, kept so a tap can be resolved to an offset.
    val layout = remember(page.text) { mutableStateOf<TextLayoutResult?>(null) }

    BasicText(
        text = coloured,
        style = RamsType.body(fontSize).copy(color = t.inkMuted),
        onTextLayout = { layout.value = it },
        modifier = modifier.pointerInput(page.text) {
            detectTapGestures { position ->
                val result = layout.value ?: return@detectTapGestures
                val offset = result.getOffsetForPosition(position)
                page.text.sentenceAt(offset)?.let(onTapSentence)
            }
        },
    )
}

/**
 * Four strengths, so the page says where the voice is without shouting: the
 * text at rest is grey, the sentence coming next leans in, the sentence being
 * read is full-strength ink, and the two or three words being spoken carry the
 * only orange on the screen.
 *
 * Nothing here changes a font metric. Giving the spoken word a heavier cut
 * makes it wider, which re-breaks the line and makes the paragraph twitch word
 * by word as the marker travels. Colour and background only.
 */
private fun colour(
    source: AnnotatedString,
    currentSentenceId: Int,
    wordRange: IntRange?,
    t: RamsTheme,
): AnnotatedString = buildAnnotatedString {
    // Carries the sentence annotations and paragraph styles over with it.
    append(source)
    addStyle(SpanStyle(color = t.inkMuted), 0, length)

    val nextSentenceId = currentSentenceId + 1
    var sentenceStart = -1
    var sentenceEnd = -1

    for (annotation in source.getStringAnnotations(SENTENCE_TAG, 0, source.length)) {
        val id = annotation.item.toIntOrNull() ?: continue
        when (id) {
            currentSentenceId -> {
                addStyle(SpanStyle(color = t.ink), annotation.start, annotation.end)
                // The whole of the sentence that is on this page, not just the
                // first run of it: the marker is clamped into this below.
                sentenceStart =
                    if (sentenceStart < 0) annotation.start else minOf(sentenceStart, annotation.start)
                sentenceEnd = maxOf(sentenceEnd, annotation.end)
            }
            nextSentenceId ->
                addStyle(SpanStyle(color = t.inkNext), annotation.start, annotation.end)
        }
    }

    if (sentenceStart < 0 || wordRange == null || wordRange.isEmpty()) return@buildAnnotatedString

    // Word offsets count from the start of the sentence, which is not the start
    // of what is on this page: a sentence running over a page break continues
    // here mid-way. Dropping the marker whenever the arithmetic leaves the
    // string means no marker at all on exactly those pages — so clamp into the
    // part of the sentence that *is* here instead. A marker pinned to the
    // visible edge still says where the voice is; nothing says nothing.
    val wantedStart = sentenceStart + wordRange.first
    val wantedEnd = sentenceStart + wordRange.last + 1
    val lower = wantedStart.coerceIn(sentenceStart, (sentenceEnd - 1).coerceAtLeast(sentenceStart))
    val upper = maxOf(wantedEnd, lower + 1).coerceAtMost(sentenceEnd)

    if (upper > lower) {
        // A wash, the way a highlighter works: the words keep their own ink and
        // the colour lies under them. Solid accent with the text knocked out
        // white reads as a selection rather than as something being read aloud.
        addStyle(SpanStyle(background = t.marker), lower, upper)
    }
}
