package com.julianwohlleber.acimreader.eink

import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.julianwohlleber.acimreader.eink.ui.ContentsScreen
import com.julianwohlleber.acimreader.eink.ui.Eyebrow
import com.julianwohlleber.acimreader.eink.ui.LibraryScreen
import com.julianwohlleber.acimreader.eink.ui.MenuScreen
import com.julianwohlleber.acimreader.eink.ui.LocalKeys
import com.julianwohlleber.acimreader.eink.ui.Measure
import com.julianwohlleber.acimreader.eink.ui.PaperTheme
import com.julianwohlleber.acimreader.eink.ui.PaperType
import com.julianwohlleber.acimreader.eink.ui.ReadingScreen
import com.julianwohlleber.acimreader.eink.ui.SelfTestScreen
import com.julianwohlleber.acimreader.eink.ui.SettingsScreen
import com.julianwohlleber.acimreader.eink.ui.paper

/**
 * betterReader on electronic paper.
 *
 * One activity, five screens, no navigation library: a screen change here is a
 * state swap and one redraw, and anything that transitions between them would
 * be asking the panel to animate.
 */
class ReaderActivity : ComponentActivity() {

    private var keys: Keys? = null

    /** Key-downs the front-most screen took, awaiting their key-up. */
    private val consumed = HashSet<Int>()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        // The status bar is hidden rather than drawn under. Its clock
        // repaints once a minute, and on electronic paper that is a partial
        // refresh of the panel nobody asked for — on a 601 dp screen it also
        // costs 24 dp, which is most of a line of type. The navigation bar
        // stays: this phone's own keys are unknown, and an app that cannot be
        // left is worse than one that is 48 dp shorter.
        WindowCompat.setDecorFitsSystemWindows(window, true)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.statusBars())
            systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        setContent {
            val model: ReaderModel = viewModel()
            keys = model.keys

            // "Nur lesen" takes away this app's line and nothing else. Hiding
            // Android's navigation bar as well was built and measured: it is
            // another 48 dp, but the system puts up a grey full-screen notice
            // ("Viewing full screen") every single time the bar goes, not once
            // — on electronic paper that is a modal in mid-grey over the page,
            // twice per reading session. Forty-eight dp is the cheaper price.
            PaperTheme(inverted = false) {
                CompositionLocalProvider(LocalKeys provides model.keys) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(paper().paper)
                            .safeDrawingPadding()
                    ) {
                        Root(model)
                    }
                }
            }
        }
    }

    /**
     * The hardware keys go to whatever screen is in front, and to nothing else.
     *
     * The rule is the owner's and it holds across his apps: a foreground
     * element owns the keyboard and nothing underneath may fire through it.
     * [Keys] enforces it in one place rather than screen by screen, so a screen
     * added later is covered without anyone remembering to cover it.
     */
    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keys?.dispatch(keyCode) == true) {
            consumed.add(keyCode)
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    /**
     * Swallow the key-up of a key the page already used, and nothing else.
     *
     * Android raises the volume panel on key-up, so consuming only the key-down
     * turns a page *and* shows the slider. Only the keys actually taken are
     * remembered, because an earlier version returned false for every other key
     * without calling `super` — which quietly swallowed Back, and the reader
     * could not leave the page at all. Found by running it, not by reading it.
     */
    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if (consumed.remove(keyCode)) return true
        return super.onKeyUp(keyCode, event)
    }
}

@Composable
private fun Root(model: ReaderModel) {
    val screen by model.screen.collectAsStateWithLifecycle()
    val book by model.book.collectAsStateWithLifecycle()
    val spec by model.spec.collectAsStateWithLifecycle()
    val opening by model.opening.collectAsStateWithLifecycle()

    val flashing by model.panel.flashing.collectAsStateWithLifecycle()

    BackHandler(enabled = screen != Screen.LIBRARY) { model.back() }

    when (screen) {
        Screen.LIBRARY -> LibraryScreen(model)
        Screen.SELFTEST -> SelfTestScreen(model)
        Screen.MENU -> MenuScreen(model)
        Screen.SETTINGS -> SettingsScreen(model)
        Screen.CONTENTS -> book?.let { ContentsScreen(model, it) } ?: LibraryScreen(model)
        Screen.READING -> {
            val loaded = book
            val which = spec
            if (loaded == null || which == null || opening) Opening(which?.title)
            else ReadingScreen(model, loaded, which)
        }
    }

    // The whole window, black, for one short moment: the only portable way to
    // ask an electronic-paper controller for a full refresh. It sits here
    // rather than inside the page because a controller decides from how much of
    // the *screen* changed — covering only the text column would be a large
    // partial update, which is the thing being cleared.
    if (flashing) Box(Modifier.fillMaxSize().background(paper().ink))
}

/**
 * The seconds the corpus takes to parse, said in words.
 *
 * ICU's sentence-break rules over 1.5 M characters cost about six seconds on a
 * phone of this class, once, and the result is cached — so this is shown at the
 * first launch and almost never again. No spinner: a rotating thing on
 * electronic paper is one partial refresh per frame.
 */
@Composable
private fun Opening(title: String?) {
    val p = paper()
    Column(
        Modifier.fillMaxSize().padding(Measure.margin),
        verticalArrangement = Arrangement.Center,
    ) {
        Eyebrow(title ?: "betterReader")
        Spacer(Modifier.height(Measure.unit))
        BasicText("Das Buch wird geöffnet", style = PaperType.title(22f).copy(color = p.ink))
        Spacer(Modifier.height(Measure.unit))
        BasicText(
            "Beim ersten Mal werden die Sätze gezählt. Danach geht es sofort.",
            style = PaperType.label.copy(color = p.ink),
        )
    }
}
