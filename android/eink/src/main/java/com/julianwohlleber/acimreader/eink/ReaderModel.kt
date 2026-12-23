package com.julianwohlleber.acimreader.eink

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.julianwohlleber.acimreader.audio.AudioReader
import com.julianwohlleber.acimreader.audio.ModelSpec
import com.julianwohlleber.acimreader.data.AcimBook
import com.julianwohlleber.acimreader.data.BookSpec
import com.julianwohlleber.acimreader.data.Corpus
import com.julianwohlleber.acimreader.data.Shelf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Screen { LIBRARY, READING, MENU, CONTENTS, SETTINGS, SELFTEST }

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

    private val _opening = MutableStateFlow(false)
    val opening: StateFlow<Boolean> = _opening.asStateFlow()

    /** First sentence of the page on screen. */
    private val _viewSentenceId = MutableStateFlow(0)
    val viewSentenceId: StateFlow<Int> = _viewSentenceId.asStateFlow()

    private val _followingAudio = MutableStateFlow(true)
    val followingAudio: StateFlow<Boolean> = _followingAudio.asStateFlow()

    private val _marker = MutableStateFlow(settings.marker)
    val marker: StateFlow<Marker> = _marker.asStateFlow()

    private val _fontSize = MutableStateFlow(settings.fontSize)
    val fontSize: StateFlow<Float> = _fontSize.asStateFlow()

    private val _lightVoice = MutableStateFlow(settings.lightVoice)
    val lightVoice: StateFlow<Boolean> = _lightVoice.asStateFlow()

    private val _flashEvery = MutableStateFlow(settings.flashEvery)
    val flashEvery: StateFlow<Int> = _flashEvery.asStateFlow()

    private val _volumeTurnsPages = MutableStateFlow(settings.volumeTurnsPages)
    val volumeTurnsPages: StateFlow<Boolean> = _volumeTurnsPages.asStateFlow()

    /**
     * The word marker, slowed down on purpose.
     *
     * [AudioReader.currentWordRange] republishes as often as the words change,
     * which on a phone is the right rate and here is a partial refresh several
     * times a second. Debounced so the page redraws when the marker has settled
     * on a word rather than while it is passing through one. 450 ms is longer
     * than most words and shorter than most phrases.
     */
    @OptIn(FlowPreview::class)
    val wordRange: StateFlow<IntRange?> = MutableStateFlow<IntRange?>(null).also { out ->
        viewModelScope.launch {
            reader.currentWordRange
                .debounce(WORD_SETTLE_MS)
                .distinctUntilChanged()
                .collect { out.value = it }
        }
    }.asStateFlow()

    /**
     * Where the pages of the chapter on screen begin.
     *
     * Only the reading view knows how big a page is, so only it can paginate —
     * but the header's counter and the page buttons sit outside the box it
     * measures in. Rather than report a movement back the way the phone build's
     * pager does, the view publishes a *description*: the first sentence id of
     * each page of the chapter it just laid out. Everything else is derived
     * from it, and a list of ints compares by value, so republishing the same
     * layout changes nothing.
     */
    private val _pageStarts = MutableStateFlow<List<Int>>(emptyList())
    val pageStarts: StateFlow<List<Int>> = _pageStarts.asStateFlow()

    fun setPageStarts(starts: List<Int>) {
        if (_pageStarts.value != starts) _pageStarts.value = starts
    }

    /** Where each book was left, for the library. */
    fun savedPosition(of: BookSpec): Int = reader.savedPosition(of)

    // MARK: - Opening a book

    fun open(spec: BookSpec) {
        if (_spec.value == spec && _book.value != null) {
            _screen.value = Screen.READING
            return
        }
        _opening.value = true
        _screen.value = Screen.READING
        viewModelScope.launch {
            val loaded = withContext(Dispatchers.IO) { Corpus.load(getApplication(), spec) }
            _spec.value = spec
            _book.value = loaded
            settings.lastBookId = spec.id
            // The voice is chosen by the book's language, not by the reader:
            // an English-only model reading Faust is the failure this version
            // exists to remove.
            reader.attach(loaded, spec, voiceFor(spec))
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
        _screen.value = Screen.LIBRARY
    }

    // MARK: - Screens

    fun go(to: Screen) {
        _screen.value = to
    }

    /** Back out of a screen to the page, or out of the page to the shelf. */
    fun back(): Boolean = when (_screen.value) {
        Screen.READING -> { closeBook(); true }
        Screen.LIBRARY -> false
        else -> { _screen.value = Screen.READING; true }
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

    fun setMarker(value: Marker) {
        settings.marker = value
        _marker.value = value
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

    override fun onCleared() {
        reader.release()
        super.onCleared()
    }

    private companion object {
        const val WORD_SETTLE_MS = 450L
    }
}
