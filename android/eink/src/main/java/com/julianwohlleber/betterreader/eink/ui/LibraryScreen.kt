package com.julianwohlleber.betterreader.eink.ui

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
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.julianwohlleber.betterreader.data.BookSpec
import com.julianwohlleber.betterreader.data.Kind
import com.julianwohlleber.betterreader.data.Shelf
import com.julianwohlleber.betterreader.eink.Articles
import com.julianwohlleber.betterreader.eink.ReaderModel
import com.julianwohlleber.betterreader.eink.Screen

/**
 * The shelf, in two tabs: the books, those that ship with the reader and those
 * sent to it, and the articles. What was sent arrives from betterWeb and can be
 * removed; those that ship cannot.
 *
 * No covers: a cover on two tones is a rectangle with a title in it, which is
 * what the row already is. Each text says where it was left, because on a
 * device with one button that is the only thing worth knowing before opening
 * it.
 */
@Composable
fun LibraryScreen(model: ReaderModel) {
    val p = paper()
    val kind by model.shelf.collectAsStateWithLifecycle()
    val articles by model.articles.specs.collectAsStateWithLifecycle()
    val state by model.articles.state.collectAsStateWithLifecycle()
    val removed by model.removed.collectAsStateWithLifecycle()
    val shown = if (kind == Kind.BOOK) Shelf.books + articles.filter { it.kind == Kind.BOOK }
    else articles.filter { it.kind == Kind.ARTICLE }

    Column(Modifier.fillMaxSize().background(p.paper)) {
        Column(Modifier.padding(horizontal = Measure.margin, vertical = Measure.x(1.5f))) {
            BasicText("betterReader", style = PaperType.title(24f).copy(color = p.ink))
            Spacer(Modifier.height(4.dp))
            // The one line that is always there says what is worth saying, so
            // a server out of reach moves nothing on the page.
            Eyebrow(
                if (kind == Kind.ARTICLE && state == Articles.State.Unreachable) {
                    "Server nicht erreichbar"
                } else {
                    "liest vor, ohne Netz"
                }
            )
        }
        Row(Modifier.fillMaxWidth()) {
            Tab("Books", kind == Kind.BOOK, Modifier.weight(1f)) { model.show(Kind.BOOK) }
            Tab("Articles", kind == Kind.ARTICLE, Modifier.weight(1f)) { model.show(Kind.ARTICLE) }
        }
        Rule(strong = true)

        if (shown.isEmpty()) {
            Box(Modifier.weight(1f).padding(Measure.margin)) {
                BasicText(
                    if (state == Articles.State.NoServer) "Kein Server eingerichtet."
                    else "Noch keine Artikel. Im Browser auf das Zeichen von betterWeb klicken, " +
                        "dann erscheinen sie hier.",
                    style = PaperType.label.copy(color = p.ink),
                )
            }
        } else {
            LazyColumn(Modifier.weight(1f), flingBehavior = NoFling) {
                items(shown.size, key = { shown[it].id }) { index ->
                    val spec = shown[index]
                    BookRow(
                        spec,
                        model.savedPosition(spec),
                        onRemove = if (spec.file != null) ({ model.remove(spec) }) else null,
                    ) { model.open(spec) }
                    Rule()
                }
            }
        }

        Row(
            Modifier.fillMaxWidth().padding(Measure.unit),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Beside the row's own target, so a wrong tap has a way back.
            if (removed != null) PaperButton("Zurückholen") { model.bringBack() }
            Spacer(Modifier.weight(1f))
            PaperButton("Selbsttest") { model.go(Screen.SELFTEST) }
            Spacer(Modifier.width(Measure.unit))
            PaperGlyphButton(Glyph.SETTINGS, "Einstellungen") { model.go(Screen.SETTINGS) }
        }
    }
}

/** Half the width each. The chosen one is inverted, the rule below joins them. */
@Composable
private fun Tab(text: String, chosen: Boolean, modifier: Modifier, onChoose: () -> Unit) {
    val p = paper()
    Column(modifier.background(if (chosen) p.ink else p.paper).tap(label = text, onClick = onChoose)) {
        Rule()
        Box(Modifier.fillMaxWidth().height(Measure.target), contentAlignment = Alignment.Center) {
            BasicText(text, style = PaperType.button.copy(color = if (chosen) p.paper else p.ink))
        }
    }
}

@Composable
private fun BookRow(
    spec: BookSpec,
    savedSentenceId: Int,
    onRemove: (() -> Unit)?,
    onOpen: () -> Unit,
) {
    val p = paper()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier
                .weight(1f)
                .tap(label = "${spec.title} öffnen", onClick = onOpen)
                .padding(start = Measure.margin, top = Measure.x(2f), bottom = Measure.x(2f)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // A book mark rather than a cover: the language, which on this
            // shelf is also which voice will read it.
            Box(
                Modifier.width(44.dp).height(44.dp).border(Measure.ruleStrong, p.ink),
                contentAlignment = Alignment.Center,
            ) {
                BasicText(
                    spec.locale.language.uppercase().take(2),
                    style = PaperType.mono.copy(color = p.ink),
                )
            }
            Spacer(Modifier.width(Measure.x(1.5f)))
            Column(Modifier.weight(1f)) {
                BasicText(
                    spec.title,
                    style = PaperType.title(if (spec.kind == Kind.ARTICLE) 17f else 19f).copy(color = p.ink),
                    maxLines = if (spec.kind == Kind.ARTICLE) 3 else 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (spec.author.isNotEmpty()) {
                    BasicText(
                        spec.author,
                        style = PaperType.label.copy(color = p.ink),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(2.dp))
                BasicText(
                    if (savedSentenceId > 0) "fortsetzen · Satz $savedSentenceId" else spec.edition,
                    style = PaperType.mono.copy(color = p.ink),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (onRemove == null) {
                Spacer(Modifier.width(Measure.unit))
                PaperGlyph(Glyph.OPEN, p.ink, 22.dp)
                Spacer(Modifier.width(Measure.margin))
            }
        }
        if (onRemove != null) {
            Box(
                Modifier
                    .width(Measure.target + Measure.unit)
                    .height(Measure.target + Measure.x(2f))
                    .tap(label = "${spec.title} entfernen", onClick = onRemove),
                contentAlignment = Alignment.Center,
            ) { PaperGlyph(Glyph.REMOVE, p.ink, 20.dp) }
        }
    }
}
