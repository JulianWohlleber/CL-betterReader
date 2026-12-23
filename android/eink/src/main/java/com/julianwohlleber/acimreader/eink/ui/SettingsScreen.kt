package com.julianwohlleber.acimreader.eink.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.julianwohlleber.acimreader.eink.Marker
import com.julianwohlleber.acimreader.eink.ReaderModel
import com.julianwohlleber.acimreader.eink.Screen

/**
 * Settings, each one with what it costs.
 *
 * Three of the five exist because the target device could not be measured from
 * this machine: the voice tier, the marker, and how often the panel is flashed.
 * Each says in a line what it does to the screen or to the speed, so the reader
 * can set them from what the self-test shows rather than from taste.
 */
@Composable
fun SettingsScreen(model: ReaderModel) {
    val p = paper()
    val marker by model.marker.collectAsStateWithLifecycle()
    val fontSize by model.fontSize.collectAsStateWithLifecycle()
    val light by model.lightVoice.collectAsStateWithLifecycle()
    val flash by model.flashEvery.collectAsStateWithLifecycle()
    val volume by model.volumeTurnsPages.collectAsStateWithLifecycle()
    val rate by model.reader.rate.collectAsStateWithLifecycle()

    Column(Modifier.fillMaxSize().background(p.paper)) {
        ScreenHeading("Einstellungen", onBack = { model.back() })
        Rule(strong = true)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {

            Section("Schriftgröße")
            Stepper(
                value = "${fontSize.toInt()} pt",
                onLess = { model.setFontSize(fontSize - 1f) },
                onMore = { model.setFontSize(fontSize + 1f) },
            )

            Section("Markierung")
            for (option in Marker.entries) {
                Choice(
                    title = option.label,
                    note = option.note,
                    chosen = option == marker,
                ) { model.setMarker(option) }
            }

            Section("Stimme")
            Choice(
                title = "Volle Stimme — 22,05 kHz",
                note = "Die bessere Aufnahme. Standard.",
                chosen = !light,
            ) { model.setLightVoice(false) }
            Choice(
                title = "Leichtere Stimme — 16 kHz",
                note = "Gemessen 30 % schneller, hörbar matter. " +
                    "Nehmen, wenn der Selbsttest knapp ausfällt.",
                chosen = light,
            ) { model.setLightVoice(true) }

            Section("Tempo")
            Stepper(
                value = String.format("%.2f×", rate),
                onLess = { model.reader.setRate(rate - 0.05f) },
                onMore = { model.reader.setRate(rate + 0.05f) },
            )

            Section("Vollbild-Auffrischung")
            Note(
                "Jede Bewegung auf dem Schirm ist eine Teil-Auffrischung und " +
                    "hinterlässt einen Rest des alten Bildes. Ein kurzes " +
                    "Schwarzbild räumt ihn weg. Wie viele Teil-Auffrischungen " +
                    "dieses Gerät verträgt, steht hier nicht gemessen — " +
                    "0 schaltet es ab."
            )
            Stepper(
                value = if (flash == 0) "aus" else "alle $flash",
                onLess = { model.setFlashEvery(flash - 2) },
                onMore = { model.setFlashEvery(flash + 2) },
            )

            Section("Tasten")
            Choice(
                title = "Lautstärkewippe blättert",
                note = "Nur auf der Leseseite. Sonst regelt sie wie immer.",
                chosen = volume,
            ) { model.setVolumeTurnsPages(!volume) }

            Spacer(Modifier.height(Measure.x(2f)))
            Row(Modifier.fillMaxWidth().padding(horizontal = Measure.margin)) {
                PaperButton("Selbsttest", Modifier.fillMaxWidth()) {
                    model.go(Screen.SELFTEST)
                }
            }
            Spacer(Modifier.height(Measure.x(3f)))
        }
    }
}

@Composable
fun Section(title: String) {
    Column {
        Spacer(Modifier.height(Measure.x(2f)))
        Eyebrow(title, Modifier.padding(horizontal = Measure.margin))
        Spacer(Modifier.height(Measure.unit))
        Rule()
    }
}

@Composable
fun Note(text: String) {
    BasicText(
        text,
        style = PaperType.label.copy(color = paper().ink),
        modifier = Modifier.padding(horizontal = Measure.margin, vertical = Measure.unit),
    )
}

/**
 * One of a set.
 *
 * Chosen is said with a filled square and a heavier title, never with a tick in
 * a colour — there is no colour, and a thin tick outline would dither to grey.
 */
@Composable
fun Choice(title: String, note: String?, chosen: Boolean, onChoose: () -> Unit) {
    val p = paper()
    Row(
        Modifier
            .fillMaxWidth()
            .tap(label = title, onClick = onChoose)
            .padding(horizontal = Measure.margin, vertical = Measure.x(1.5f)),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            Modifier
                .size(20.dp)
                .background(if (chosen) p.ink else p.paper)
                .then(if (chosen) Modifier else Modifier.border(Measure.rule, p.ink)),
        )
        Spacer(Modifier.width(Measure.x(1.5f)))
        Column(Modifier.weight(1f)) {
            BasicText(
                title,
                style = if (chosen) {
                    PaperType.title(17f).copy(color = p.ink)
                } else {
                    PaperType.body(17f).copy(color = p.ink)
                },
            )
            if (note != null) {
                Spacer(Modifier.height(2.dp))
                BasicText(note, style = PaperType.mono.copy(color = p.ink))
            }
        }
    }
}

/** Minus, value, plus. No slider: a slider is a drag, and a drag is a smear. */
@Composable
fun Stepper(value: String, onLess: () -> Unit, onMore: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Measure.margin, vertical = Measure.unit),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PaperButton("−", onClick = onLess)
        Spacer(Modifier.width(Measure.x(1.5f)))
        BasicText(
            value,
            style = PaperType.title(18f).copy(color = paper().ink),
            modifier = Modifier.weight(1f),
        )
        PaperButton("+", onClick = onMore)
    }
}
