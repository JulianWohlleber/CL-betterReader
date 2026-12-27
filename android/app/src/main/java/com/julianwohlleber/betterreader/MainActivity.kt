package com.julianwohlleber.betterreader

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.julianwohlleber.betterreader.data.Shelf
import androidx.lifecycle.viewmodel.compose.viewModel
import com.julianwohlleber.betterreader.ui.Grid
import com.julianwohlleber.betterreader.ui.LocalRamsTheme
import com.julianwohlleber.betterreader.ui.PanelLabel
import com.julianwohlleber.betterreader.ui.RamsTheme
import com.julianwohlleber.betterreader.ui.RamsType
import com.julianwohlleber.betterreader.ui.ReaderScreen

class MainActivity : ComponentActivity() {

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        enableEdgeToEdge()
        setContent {
            val theme = RamsTheme(isDark = isSystemInDarkTheme())
            CompositionLocalProvider(LocalRamsTheme provides theme) {
                Box(Modifier.fillMaxSize().background(theme.paper).safeDrawingPadding()) {
                    Root()
                }
            }
        }
    }
}

@Composable
private fun Root() {
    val model: ReaderViewModel = viewModel()
    val book by model.book.collectAsStateWithLifecycle()
    // Kept here rather than in the reader: it changes what a page holds, not
    // what the voice says.
    var fontSize by remember { mutableFloatStateOf(19f) }

    val loaded = book
    if (loaded == null) {
        Opening()
    } else {
        ReaderScreen(
            model = model,
            book = loaded,
            fontSize = fontSize,
            onFontSize = { fontSize = it },
        )
    }
}

/** The second or two the corpus takes to parse. */
@Composable
private fun Opening() {
    val t = LocalRamsTheme.current
    Column(
        Modifier.fillMaxSize().padding(Grid.margin),
        verticalArrangement = Arrangement.Center,
    ) {
        PanelLabel(Shelf.first.title)
        Spacer(Modifier.height(Grid.unit))
        BasicText("Opening the book", style = RamsType.bold(24f).copy(color = t.ink))
        Spacer(Modifier.height(Grid.x(2f)))
        Box(Modifier.fillMaxWidth(0.2f).height(2.dp).background(t.accent))
    }
}
