package com.julianwohlleber.betterreader.eink.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.layout.Box
import com.julianwohlleber.betterreader.eink.Keys
import com.julianwohlleber.betterreader.eink.ReaderModel
import com.julianwohlleber.betterreader.eink.Screen

/**
 * The menu: a panel lying over the foot of the page, not a screen.
 *
 * It replaced a full screen, and the reason is arithmetic. A panel over the
 * lower third rewrites a third of the panel when it opens and that same third
 * when it closes. A screen rewrites all of it, twice. The page also stays
 * readable behind it, which matters for a menu opened by mistake.
 *
 * **It owns the keys while it is up.** The page below is still composed, and
 * its volume-rocker handler is still on the stack — so this pushes its own on
 * top and swallows the page keys. A control in front never lets the thing
 * behind it act; that rule is the reason [Keys] is a stack and not a field.
 *
 * There is no scrim. A scrim is grey, and there is no grey here. The dismiss
 * area is simply the rest of the page, which is invisible and the whole point:
 * a tap anywhere outside puts the menu away.
 *
 * It stops short of the line of controls at the foot, rather than covering it.
 * The menu glyph that opened it is in that line, and a hand reaches back to
 * where it just was — over the panel, that same spot was "Bibliothek", which
 * shuts the book.
 */
@Composable
fun MenuPanel(model: ReaderModel) {
    val p = paper()
    val following by model.followingAudio.collectAsStateWithLifecycle()

    OwnsKeys {
        // Everything, not only the page keys: nothing behind a panel moves.
        it in Keys.PAGE_BACK || it in Keys.PAGE_ON
    }

    Box(Modifier.fillMaxSize()) {
        // Tap anywhere off the panel to put it away — but not on the line of
        // controls, which keeps its own taps.
        Box(
            Modifier
                .fillMaxSize()
                .padding(bottom = Measure.foot)
                .tap(label = "Menü schließen") { model.setMenuOpen(false) }
        )

        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = Measure.foot)
                .fillMaxWidth()
                .background(p.paper)
                .border(Measure.ruleStrong, p.ink)
                .padding(Measure.x(1.5f)),
        ) {
            PaperButton("Nur lesen", Modifier.fillMaxWidth(), filled = true) {
                model.setMinimized(true)
                model.setMenuOpen(false)
            }
            if (!following) {
                Spacer(Modifier.height(Measure.unit))
                PaperButton("Zurück zur Stimme", Modifier.fillMaxWidth()) {
                    model.returnToAudio()
                    model.setMenuOpen(false)
                }
            }
            Spacer(Modifier.height(Measure.unit))
            PaperButton("Inhalt", Modifier.fillMaxWidth()) { model.go(Screen.CONTENTS) }
            Spacer(Modifier.height(Measure.unit))
            PaperButton("Einstellungen", Modifier.fillMaxWidth()) { model.go(Screen.SETTINGS) }
            Spacer(Modifier.height(Measure.unit))
            PaperButton("Bibliothek", Modifier.fillMaxWidth()) { model.closeBook() }
        }
    }
}
