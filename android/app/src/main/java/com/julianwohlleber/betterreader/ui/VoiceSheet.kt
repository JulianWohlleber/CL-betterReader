package com.julianwohlleber.betterreader.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.julianwohlleber.betterreader.audio.AudioReader
import com.julianwohlleber.betterreader.audio.ModelSpec
import com.julianwohlleber.betterreader.audio.Voice

/**
 * The voice panel: which voice, how fast, how large, and which engine.
 *
 * The engine is a visible choice rather than a hidden constant because the two
 * are not interchangeable on this phone, and the panel says so plainly instead
 * of letting the reader discover it as a stutter.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VoiceSheet(
    reader: AudioReader,
    fontSize: Float,
    onFontSize: (Float) -> Unit,
    onDismiss: () -> Unit,
) {
    val t = theme()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val voice by reader.voice.collectAsStateWithLifecycle()
    val rate by reader.rate.collectAsStateWithLifecycle()
    val model by reader.model.collectAsStateWithLifecycle()
    val loading by reader.isLoadingModel.collectAsStateWithLifecycle()
    val progress by reader.loadProgress.collectAsStateWithLifecycle()
    val error by reader.engineError.collectAsStateWithLifecycle()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = t.paper,
        dragHandle = null,
    ) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {

            Column(
                Modifier
                    .fillMaxWidth()
                    .hairline(t, top = false)
                    .padding(horizontal = Grid.margin)
                    .padding(top = Grid.x(3f), bottom = Grid.x(2f)),
            ) {
                PanelLabel("Voice")
                Spacer(Modifier.height(Grid.unit))
                BasicText("How it reads", style = RamsType.bold(22f).copy(color = t.ink))
            }

            error?.let { message ->
                Box(
                    Modifier
                        .fillMaxWidth()
                        .background(t.surface)
                        .padding(Grid.margin),
                ) {
                    BasicText(message, style = RamsType.body(13f).copy(color = t.accent))
                }
            }

            Section("The voice")
            for (option in Voice.entries) {
                PanelRow(selected = option == voice, onClick = { reader.setVoice(option) }) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = Grid.margin)
                            .padding(vertical = Grid.x(1.75f)),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            BasicText(
                                text = option.title,
                                style = RamsType.medium(16f).copy(
                                    color = if (option == voice) t.ink else t.inkMuted
                                ),
                            )
                            BasicText(
                                text = option.describedAs,
                                style = RamsType.body(12f).copy(color = t.label),
                            )
                        }
                        PanelLabel(option.modelName(model))
                        if (option == voice) {
                            Spacer(Modifier.width(Grid.unit))
                            Box(Modifier.size(Grid.x(2f), 2.dp).background(t.accent))
                        }
                    }
                }
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .tappable { reader.preview(voice) }
                    .padding(horizontal = Grid.margin)
                    .padding(vertical = Grid.x(2f)),
            ) {
                PanelLabel("Hear it", color = t.accent)
            }

            Section("Speed")
            Stepper(
                value = "%.2f×".format(rate),
                onLess = { reader.setRate(rate - 0.05f) },
                onMore = { reader.setRate(rate + 0.05f) },
            )

            Section("Type size")
            Stepper(
                value = "${fontSize.toInt()} pt",
                onLess = { onFontSize((fontSize - 1f).coerceAtLeast(14f)) },
                onMore = { onFontSize((fontSize + 1f).coerceAtMost(28f)) },
            )

            Section("The engine")
            // Only the two whose weights are in this APK. ModelSpec.all also
            // carries the piper voices, which ship with the e-ink reader.
            for (option in listOf(ModelSpec.Supertonic, ModelSpec.Kokoro)) {
                PanelRow(selected = option == model, onClick = { reader.setModel(option) }) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = Grid.margin)
                            .padding(vertical = Grid.x(1.75f)),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            BasicText(
                                text = option.label,
                                style = RamsType.medium(15f).copy(
                                    color = if (option == model) t.ink else t.inkMuted
                                ),
                            )
                            BasicText(
                                // Measured on this phone, not claimed.
                                text = when (option) {
                                    ModelSpec.Supertonic ->
                                        "Keeps up with itself here — about half real time"
                                    ModelSpec.Kokoro ->
                                        "The warmer voice, but 3.8× real time on this phone: " +
                                            "it will stop between sentences"
                                    // The piper voices exist in ModelSpec since
                                    // the engine moved to 1.13.8, but their
                                    // weights ship with the e-ink reader, not
                                    // with this one; `models` below keeps them
                                    // off this list.
                                    else -> option.label
                                },
                                style = RamsType.body(12f).copy(color = t.label),
                            )
                        }
                        if (option == model) {
                            Spacer(Modifier.width(Grid.unit))
                            Box(Modifier.size(Grid.x(2f), 2.dp).background(t.accent))
                        }
                    }
                }
            }

            if (loading) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Grid.margin)
                        .padding(vertical = Grid.x(2f))
                        .height(2.dp)
                        .background(t.hairline),
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(progress.coerceIn(0f, 1f))
                            .height(2.dp)
                            .background(t.accent)
                    )
                }
            }

            Spacer(Modifier.height(Grid.x(5f)))
        }
    }
}

@Composable
private fun Section(title: String) {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Grid.margin)
            .padding(top = Grid.x(3f), bottom = Grid.unit),
    ) {
        PanelLabel(title)
    }
}

/** Two keys and a reading, as on a Braun front panel. */
@Composable
private fun Stepper(value: String, onLess: () -> Unit, onMore: () -> Unit) {
    val t = theme()
    Row(
        Modifier
            .fillMaxWidth()
            .hairline(t, top = false)
            .padding(horizontal = Grid.margin)
            .padding(vertical = Grid.unit),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicText(
            text = value,
            style = RamsType.medium(16f).copy(color = t.ink),
            modifier = Modifier.weight(1f),
        )
        Key("–", onLess)
        Spacer(Modifier.width(Grid.unit))
        Key("+", onMore)
    }
}

@Composable
private fun Key(glyph: String, onClick: () -> Unit) {
    val t = theme()
    Box(
        Modifier
            .size(Grid.x(5f))
            .background(t.surface)
            .tappable(onClick),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(glyph, style = RamsType.medium(18f).copy(color = t.ink))
    }
}
