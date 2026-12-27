package com.julianwohlleber.betterreader.eink

import android.Manifest
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import androidx.lifecycle.viewmodel.compose.viewModel
import com.julianwohlleber.betterreader.eink.ui.ContentsScreen
import com.julianwohlleber.betterreader.eink.ui.Eyebrow
import com.julianwohlleber.betterreader.eink.ui.LibraryScreen
import com.julianwohlleber.betterreader.eink.ui.LocalKeys
import com.julianwohlleber.betterreader.eink.ui.Measure
import com.julianwohlleber.betterreader.eink.ui.PaperTheme
import com.julianwohlleber.betterreader.eink.ui.PaperType
import com.julianwohlleber.betterreader.eink.ui.ReadingScreen
import com.julianwohlleber.betterreader.eink.ui.SelfTestScreen
import com.julianwohlleber.betterreader.eink.ui.SettingsScreen
import com.julianwohlleber.betterreader.eink.ui.paper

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

    /** Rocker keys being held down, which are the volume and not a page. */
    private val held = HashSet<Int>()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        // Any volume the system handles itself belongs to the music stream,
        // which is the stream the voice plays on. Without this the rocker
        // moves the ring volume while a book is being read aloud, which is
        // what the owner found on the device.
        volumeControlStream = AudioManager.STREAM_MUSIC
        askForNotifications()
        SyncJob.schedule(this)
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

    override fun onStart() {
        super.onStart()
        // Every return to the app, so what was saved a minute ago is there.
        lifecycleScope.launch(Dispatchers.IO) { Articles.of(application).sync() }
    }

    /**
     * The hardware keys go to whatever screen is in front, and to nothing else.
     *
     * The rule is the owner's and it holds across his apps: a foreground
     * element owns the keyboard and nothing underneath may fire through it.
     * [Keys] enforces it in one place rather than screen by screen, so a screen
     * added later is covered without anyone remembering to cover it.
     *
     * The volume rocker is the exception that proves it, and the reason is on
     * the side of the phone: those two keys have a printed purpose. The page
     * claims them, so on the device the volume could not be changed at all
     * while reading. They are therefore not decided on the way down —
     *
     *  - a **tap** turns the page, on release;
     *  - a **hold** changes the volume, with the system's own slider.
     *
     * Deciding on release is what keeps a hold from also turning a page first,
     * which on electronic paper would be a full page redraw before the slider
     * even appeared.
     */
    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode in ROCKER) {
            if (event != null && event.repeatCount > 0) {
                held.add(keyCode)
                step(keyCode)
                return true
            }
            // Whether this is a page or a volume step is not known yet.
            return true
        }
        if (keys?.dispatch(keyCode) == true) {
            consumed.add(keyCode)
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    /** Raise or lower the music volume, and show the system's slider for it. */
    private fun step(keyCode: Int) {
        val audio = getSystemService(AudioManager::class.java) ?: return
        audio.adjustStreamVolume(
            AudioManager.STREAM_MUSIC,
            if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) {
                AudioManager.ADJUST_RAISE
            } else {
                AudioManager.ADJUST_LOWER
            },
            AudioManager.FLAG_SHOW_UI,
        )
    }

    /**
     * Ask once for the right to post a notification.
     *
     * Android 13 and later will not show the media controls without it: the
     * player in the shade is built out of a notification, and a notification
     * the app may not post is a player that does not exist. Declined, the
     * reading still works — it simply cannot be paused from outside.
     */
    private fun askForNotifications() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) return
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
            .launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode in ROCKER) {
            // A hold has already done its work on the way down.
            if (held.remove(keyCode)) return true
            // A tap: the page first refusal, then the volume. On a screen that
            // does not page — the shelf, the settings — this is every tap, and
            // the rocker behaves the way the phone's own apps behave.
            if (keys?.dispatch(keyCode) != true) step(keyCode)
            return true
        }
        if (consumed.remove(keyCode)) return true
        return super.onKeyUp(keyCode, event)
    }

    private companion object {
        val ROCKER = setOf(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN)
    }
}

@Composable
private fun Root(model: ReaderModel) {
    val screen by model.screen.collectAsStateWithLifecycle()
    val book by model.book.collectAsStateWithLifecycle()
    val spec by model.spec.collectAsStateWithLifecycle()
    val opening by model.opening.collectAsStateWithLifecycle()

    val flashing by model.panel.flashing.collectAsStateWithLifecycle()

    val menuOpen by model.menuOpen.collectAsStateWithLifecycle()
    BackHandler(enabled = screen != Screen.LIBRARY || menuOpen) { model.back() }

    when (screen) {
        Screen.LIBRARY -> LibraryScreen(model)
        Screen.SELFTEST -> SelfTestScreen(model)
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
