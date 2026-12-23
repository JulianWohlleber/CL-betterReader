package com.julianwohlleber.acimreader.eink.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.foundation.text.BasicText
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.julianwohlleber.acimreader.eink.ReaderModel
import com.julianwohlleber.acimreader.eink.Screen

/**
 * Everything the reading page used to carry along the bottom.
 *
 * It is a screen rather than a panel over the page for one reason: a panel
 * would leave the page underneath it, and on electronic paper the page coming
 * back is a second full rewrite. A screen replaces the page once and restores
 * it once, which is the same two writes a panel costs — but between them the
 * controls get the whole 601 dp, so every one of them is a full-width target
 * with its name spelled out, which is what this screen size actually wants.
 *
 * It also names the two controls that have no visible button: the margins and
 * the volume rocker. An invisible target nobody is told about is not a control.
 */
@Composable
fun MenuScreen(model: ReaderModel) {
    val p = paper()
    val following by model.followingAudio.collectAsStateWithLifecycle()
    val error by model.reader.engineError.collectAsStateWithLifecycle()

    Column(Modifier.fillMaxSize().background(p.paper)) {
        ScreenHeading("Menü") { model.back() }
        Rule(strong = true)

        Column(Modifier.padding(Measure.margin)) {
            // Play and pause are not here. They are one tap away on the page
            // itself, and a control that exists in two places is a control the
            // reader has to choose between.
            PaperButton("Nur lesen", Modifier.fillMaxWidth(), filled = true) {
                model.setMinimized(true)
                model.go(Screen.READING)
            }

            if (!following) {
                Spacer(Modifier.height(Measure.unit))
                PaperButton("Zurück zur Stimme", Modifier.fillMaxWidth()) {
                    model.returnToAudio()
                    model.go(Screen.READING)
                }
            }

            Spacer(Modifier.height(Measure.x(2f)))
            PaperButton("Inhalt", Modifier.fillMaxWidth()) { model.go(Screen.CONTENTS) }
            Spacer(Modifier.height(Measure.unit))
            PaperButton("Einstellungen", Modifier.fillMaxWidth()) { model.go(Screen.SETTINGS) }
            Spacer(Modifier.height(Measure.unit))
            PaperButton("Bibliothek", Modifier.fillMaxWidth()) { model.closeBook() }

            if (error != null) {
                Spacer(Modifier.height(Measure.x(2f)))
                Eyebrow("Stimme")
                BasicText(error!!, style = PaperType.mono.copy(color = p.ink))
            }

            Spacer(Modifier.height(Measure.x(3f)))
            Eyebrow("Ohne Knopf")
            Spacer(Modifier.height(Measure.unit))
            BasicText(
                "Linker und rechter Rand der Seite blättern. Die Lautstärkewippe " +
                    "blättert ebenfalls, solange die Seite vorn ist. Ein Tipper auf " +
                    "einen Satz schickt die Stimme dorthin. „Nur lesen\" nimmt alles " +
                    "vom Schirm außer dem Buch; ein Tipper auf die Seite holt es zurück.",
                style = PaperType.label.copy(color = p.ink),
            )
        }
    }
}
