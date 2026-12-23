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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.julianwohlleber.acimreader.data.BookSpec
import com.julianwohlleber.acimreader.data.Shelf
import com.julianwohlleber.acimreader.eink.ReaderModel
import com.julianwohlleber.acimreader.eink.Screen

/**
 * The shelf.
 *
 * No covers: a cover on two tones is a rectangle with a title in it, which is
 * what the row already is. Each book says where it was left, because on a
 * device with one button that is the only thing worth knowing before opening
 * it.
 */
@Composable
fun LibraryScreen(model: ReaderModel) {
    val p = paper()
    Column(Modifier.fillMaxSize().background(p.paper)) {
        Column(Modifier.padding(horizontal = Measure.margin, vertical = Measure.x(1.5f))) {
            BasicText("betterReader", style = PaperType.title(24f).copy(color = p.ink))
            Spacer(Modifier.height(4.dp))
            Eyebrow("liest vor, ohne Netz")
        }
        Rule(strong = true)

        LazyColumn(Modifier.weight(1f), flingBehavior = NoFling) {
            items(Shelf.books.size) { index ->
                val spec = Shelf.books[index]
                BookRow(spec, model.savedPosition(spec)) { model.open(spec) }
                Rule()
            }
        }

        Row(
            Modifier.fillMaxWidth().padding(Measure.unit),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Spacer(Modifier.weight(1f))
            PaperButton("Selbsttest") { model.go(Screen.SELFTEST) }
            Spacer(Modifier.width(Measure.unit))
            PaperGlyphButton(Glyph.SETTINGS, "Einstellungen") { model.go(Screen.SETTINGS) }
        }
    }
}

@Composable
private fun BookRow(spec: BookSpec, savedSentenceId: Int, onOpen: () -> Unit) {
    val p = paper()
    Row(
        Modifier
            .fillMaxWidth()
            .tap(label = "${spec.title} öffnen", onClick = onOpen)
            .padding(horizontal = Measure.margin, vertical = Measure.x(2f)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // A book mark rather than a cover: the language, which on this shelf is
        // also which voice will read it.
        Box(
            Modifier.width(44.dp).height(44.dp).border(Measure.ruleStrong, p.ink),
            contentAlignment = Alignment.Center,
        ) {
            BasicText(
                if (spec.language.startsWith("de")) "DE" else "EN",
                style = PaperType.mono.copy(color = p.ink),
            )
        }
        Spacer(Modifier.width(Measure.x(1.5f)))
        Column(Modifier.weight(1f)) {
            BasicText(spec.title, style = PaperType.title(19f).copy(color = p.ink), maxLines = 2)
            BasicText(spec.author, style = PaperType.label.copy(color = p.ink), maxLines = 1)
            Spacer(Modifier.height(2.dp))
            BasicText(
                if (savedSentenceId > 0) "fortsetzen · Satz $savedSentenceId" else spec.edition,
                style = PaperType.mono.copy(color = p.ink),
                maxLines = 1,
            )
        }
        Spacer(Modifier.width(Measure.unit))
        PaperGlyph(Glyph.OPEN, p.ink, 22.dp)
    }
}
