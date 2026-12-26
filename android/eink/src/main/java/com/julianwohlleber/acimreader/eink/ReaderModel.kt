package com.julianwohlleber.acimreader.eink

import android.app.Application
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.julianwohlleber.acimreader.audio.AudioReader
import com.julianwohlleber.acimreader.audio.ModelSpec
import com.julianwohlleber.acimreader.data.AcimBook
import com.julianwohlleber.acimreader.data.BookSpec
import com.julianwohlleber.acimreader.data.Corpus
import com.julianwohlleber.acimreader.data.Kind
import com.julianwohlleber.acimreader.data.Shelf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.delay
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Screen { LIBRARY, READING, CONTENTS, SETTINGS, SELFTEST }

/**
 * The reader's state, for a screen that cannot be swiped.
 *
 * **The browse/follow machine of the phone build is deliberately not here.**
 * That machine existed to reconcile a Compose pager with the voice: a swipe and
 * a programmatic scroll arrive at the model looking the same, the settle
 * handler could not tell them apart, and the day that cost is written up in
 * `CLAUDE.md`. Without swipes there is no pager and no settle. The page index
 * is state this class owns outright, and it changes in exactly three places:
 * the reader presses a page button, the reader taps a sentence, or the voice
 * crosses into another page while [followingAudio] is true. Nothing reports a
 * movement back.
 */
class ReaderModel(app: Application) : AndroidViewModel(app) {

    val reader = AudioReader(app)
    val settings = Settings(app)
    val panel = Panel(settings.flashEvery)

    /** Whatever is in front owns the hardware keys; see [Keys]. */
    val keys = Keys()

    private val _screen = MutableStateFlow(Screen.LIBRARY)
    val screen: StateFlow<Screen> = _screen.asStateFlow()

    private val _spec = MutableStateFlow<BookSpec?>(null)
    val spec: StateFlow<BookSpec?> = _spec.asStateFlow()

    private val _book = MutableStateFlow<AcimBook?>(null)
    val book: StateFlow<AcimBook?> = _book.asStateFlow()

    /**
     * Whether a book is open at all.
     *
     * [book] stays loaded after the reader leaves it — closing a book is not
     * the same as forgetting it, and reopening it should not re-parse 18 000
     * sentences. The media notification, though, must disappear the moment the
     * book is left, so "a book is open" is a fact of its own rather than
     * something inferred from a loaded book.
     */
    private val _reading = MutableStateFlow(false)

    private val _opening = MutableStateFlow(false)
    val opening: StateFlow<Boolean> = _opening.asStateFlow()

    /** First sentence of the page on screen. */
    private val _viewSentenceId = MutableStateFlow(0)
    val viewSentenceId: StateFlow<Int> = _viewSentenceId.asStateFlow()

    private val _followingAudio = MutableStateFlow(true)
    val followingAudio: StateFlow<Boolean> = _followingAudio.asStateFlow()

    private val _minimized = MutableStateFlow(settings.minimized)
    val minimized: StateFlow<Boolean> = _minimized.asStateFlow()

    /**
     * The menu, which lies over the page rather than replacing it.
     *
     * A panel covering the lower third rewrites a third of the panel when it
     * opens and the same third when it closes. A screen rewrites all of it,
     * twice. The page is also still readable behind it, which is the point of
     * a menu you opened by accident.
     */
    private val _menuOpen = MutableStateFlow(false)
    val menuOpen: StateFlow<Boolean> = _menuOpen.asStateFlow()

    fun setMenuOpen(value: Boolean) {
        _menuOpen.value = value
    }

    private val _fontSize = MutableStateFlow(settings.fontSize)
    val fontSize: StateFlow<Float> = _fontSize.asStateFlow()

    private val _lightVoice = MutableStateFlow(settings.lightVoice)
    val lightVoice: StateFlow<Boolean> = _lightVoice.asStateFlow()

    private val _flashEvery = MutableStateFlow(settings.flashEvery)
    val flashEvery: StateFlow<Int> = _flashEvery.asStateFlow()

    private val _volumeTurnsPages = MutableStateFlow(settings.volumeTurnsPages)
    val volumeTurnsPages: StateFlow<Boolean> = _volumeTurnsPages.asStateFlow()

    /**
     * Which sentences each page of the chapter on screen holds.
     *
     * Only the reading view knows how big a page is, so only it can paginate —
     * but the header's counter and the page buttons sit outside the box it
     * measures in. Rather than report a movement back the way the phone build's
     * pager does, the view publishes a *description*: first and last sentence
     * of each page of the chapter it just laid out. Everything else is derived
     * from it, and a list of ranges compares by value, so republishing the
     * same layout changes nothing.
     *
     * It is a range and not just the first sentence because a sentence can
     * span a page break and then belongs to both pages. With only the starts,
     * the counter and the text disagreed about which page a shared sentence
     * was on, and a page turn onto one moved the counter while the text stood
     * still.
     */
    private val _pageSpans = MutableStateFlow<List<IntRange>>(emptyList())
    val pageSpans: StateFlow<List<IntRange>> = _pageSpans.asStateFlow()

    fun setPageSpans(spans: List<IntRange>) {
        if (_pageSpans.value != spans) _pageSpans.value = spans
    }

    // MARK: - Articles

    val articles = Articles.of(app)

    private val _shelf = MutableStateFlow(if (settings.articlesTab) Kind.ARTICLE else Kind.BOOK)
    val shelf: StateFlow<Kind> = _shelf.asStateFlow()

    /** The article just removed, for as long as it can still be brought back. */
    private val _removed = MutableStateFlow<BookSpec?>(null)
    val removed: StateFlow<BookSpec?> = _removed.asStateFlow()
    private var removal: Job? = null

    fun show(kind: Kind) {
        settings.articlesTab = kind == Kind.ARTICLE
        _shelf.value = kind
        if (kind == Kind.ARTICLE) syncArticles()
    }

    fun syncArticles() {
        viewModelScope.launch(Dispatchers.IO) { articles.sync() }
    }

    /**
     * One tap takes an article off the shelf at once. The server hears of it
     * ten seconds later, and until then the tap can be taken back: the target
     * sits beside the one that opens the article.
     */
    fun remove(spec: BookSpec) {
        articles.hide(spec)
        _removed.value = spec
        removal?.cancel()
        removal = viewModelScope.launch {
            delay(10_000)
            _removed.value = null
            articles.settle()
            withContext(Dispatchers.IO) { articles.sync() }
        }
    }

    fun bringBack() {
        val spec = _removed.value ?: return
        removal?.cancel()
        _removed.value = null
        articles.bringBack(spec)
    }

    /** Where each book was left, for the library. */
    fun savedPosition(of: BookSpec): Int = reader.savedPosition(of)

    // MARK: - Opening a book

    fun open(spec: BookSpec) {
        if (_spec.value == spec && _book.value != null) {
            _reading.value = true
            _screen.value = Screen.READING
            return
        }
        _opening.value = true
        _screen.value = Screen.READING
        viewModelScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                runCatching { Corpus.load(getApplication(), spec) }.getOrNull()
            }
            if (loaded == null || loaded.sentenceCount == 0) {
                // An article is a file from outside; one that cannot be read
                // must not leave the reader on "Das Buch wird geöffnet".
                _opening.value = false
                _screen.value = Screen.LIBRARY
                return@launch
            }
            _spec.value = spec
            _book.value = loaded
            settings.lastBookId = spec.id
            // The voice is chosen by the book's language, not by the reader:
            // an English-only model reading Faust is the failure this version
            // exists to remove.
            reader.attach(loaded, spec, voiceFor(spec))
            _reading.value = true
            _viewSentenceId.value = reader.currentSentenceId.value
            _opening.value = false

            reader.currentSentenceId.collect { id ->
                if (_followingAudio.value && _viewSentenceId.value != id) {
                    _viewSentenceId.value = id
                }
            }
        }
    }

    private fun voiceFor(spec: BookSpec): ModelSpec =
        ModelSpec.Piper.forLanguage(spec.language, _lightVoice.value)

    fun closeBook() {
        reader.stop()
        // The service reads a null state as its notice to take the
        // notification down and stop itself.
        _reading.value = false
        NowPlaying.hide()
        _screen.value = Screen.LIBRARY
    }

    // MARK: - Screens

    fun go(to: Screen) {
        _menuOpen.value = false
        _screen.value = to
    }

    /** Back out of a screen to the page, or out of the page to the shelf. */
    fun back(): Boolean = when {
        _menuOpen.value -> { _menuOpen.value = false; true }
        _screen.value == Screen.READING -> { closeBook(); true }
        _screen.value == Screen.LIBRARY -> false
        // Settings and the self-test are reachable from the shelf as well as
        // from the page. Backing out of one of them to a page that was never
        // opened leaves the reader waiting on a book that is not coming, so
        // the shelf is the floor whenever no book is open.
        else -> {
            _screen.value = if (_reading.value) Screen.READING else Screen.LIBRARY
            true
        }
    }

    // MARK: - Moving about

    /** A page button. The voice keeps going wherever it was. */
    fun browsed(toSentence: Int, stillOnTheVoice: Boolean) {
        _viewSentenceId.value = toSentence
        _followingAudio.value = stillOnTheVoice
    }

    /** A tap in the running text moves the voice there. */
    fun tapped(sentenceId: Int) {
        reader.seek(sentenceId)
        _viewSentenceId.value = sentenceId
        _followingAudio.value = true
    }

    fun pressedPlay() {
        _followingAudio.value = true
        _viewSentenceId.value = reader.currentSentenceId.value
        reader.play()
        // A foreground service may only be started while the app is in front,
        // which a press of play guarantees. Once it is up it survives the
        // screen going off, which is the whole reason for it.
        runCatching {
            ContextCompat.startForegroundService(
                getApplication(),
                Intent(getApplication(), PlaybackService::class.java),
            )
        }
    }

    /**
     * Previous or next chapter, for a media button that has no page to look at.
     *
     * A headset, a car or the lock screen sends skip-to-track, and a chapter is
     * the only thing in a book that answers to a track. It is the chapter the
     * *voice* is in, not the page on screen: the button belongs to the voice.
     */
    private fun stepChapter(by: Int) {
        val book = _book.value ?: return
        val here = book.chapterId(reader.currentSentenceId.value)
        val target = book.chapter(here + by) ?: return
        jump(target.firstSentenceId)
    }

    fun pressedPause() = reader.pause()

    fun returnToAudio() {
        _followingAudio.value = true
        _viewSentenceId.value = reader.currentSentenceId.value
    }

    fun jump(toSentence: Int) {
        reader.seek(toSentence)
        _viewSentenceId.value = toSentence
        _followingAudio.value = true
        _screen.value = Screen.READING
    }

    // MARK: - Settings

    /** The page alone: no status line, no system bars. */
    /**
     * Reading, with nothing of the voice on the page and no voice.
     *
     * Entering it stops the reading. It is not a smaller set of controls, it
     * is the other way of using this app: the eye reads, nothing moves, and
     * there is no marker because there is nothing to mark. Leaving it does not
     * start the voice again — the reader does that, from where they now are.
     */
    fun setMinimized(value: Boolean) {
        if (value) reader.pause()
        settings.minimized = value
        _minimized.value = value
    }

    fun setFontSize(value: Float) {
        settings.fontSize = value
        _fontSize.value = settings.fontSize
    }

    fun setFlashEvery(value: Int) {
        settings.flashEvery = value
        _flashEvery.value = settings.flashEvery
        panel.every = settings.flashEvery
    }

    fun setVolumeTurnsPages(value: Boolean) {
        settings.volumeTurnsPages = value
        _volumeTurnsPages.value = value
    }

    /**
     * Switch to or from the 16 kHz voices.
     *
     * Takes effect at once, which means releasing the engine and loading
     * another 63 MB of weights, so the reader goes quiet for a few seconds.
     * Worth it: this is the one setting that exists because the target device
     * could not be measured from here.
     */
    fun setLightVoice(value: Boolean) {
        if (value == _lightVoice.value) return
        settings.lightVoice = value
        _lightVoice.value = value
        _spec.value?.let { reader.setModel(voiceFor(it)) }
    }

    /**
     * Keep the phone's own media controls fed.
     *
     * At the foot of the class and not at its head on purpose: an `init` block
     * runs in declaration order with the properties around it, so one placed
     * above the flows it reads sees them as null. That cost one crash on the
     * first start, caught by running it.
     */
    init {
        // Everything the phone's own media controls need, kept current. See
        // [NowPlaying] for why it goes through an object and not the reader.
        NowPlaying.controls = NowPlaying.Controls(
            play = ::pressedPlay,
            pause = ::pressedPause,
            nextChapter = { stepChapter(1) },
            previousChapter = { stepChapter(-1) },
        )
        viewModelScope.launch {
            combine(
                _book,
                _reading,
                reader.currentSentenceId,
                reader.isPlaying,
            ) { book, reading, sentence, playing ->
                val spec = _spec.value
                if (book == null || spec == null || !reading) null
                else NowPlaying.State(
                    heading = book.heading(sentence),
                    book = spec.title,
                    author = spec.author,
                    playing = playing,
                )
            }.collect { state ->
                if (state == null) NowPlaying.hide() else NowPlaying.show(state)
            }
        }
    }

    override fun onCleared() {
        NowPlaying.release()
        reader.release()
        super.onCleared()
    }

}
