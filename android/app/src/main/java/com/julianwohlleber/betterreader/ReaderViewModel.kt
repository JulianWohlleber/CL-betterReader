package com.julianwohlleber.betterreader

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.julianwohlleber.betterreader.audio.AudioReader
import com.julianwohlleber.betterreader.data.ParsedBook
import com.julianwohlleber.betterreader.data.Corpus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Keeps the *audio* position and the *view* position apart.
 *
 * Both are sentence ids; the view layer turns them into pages, because only it
 * knows how big a page is. The rules, from the brief:
 *
 *  - swiping moves the view only, never the audio
 *  - tapping a sentence moves the audio there
 *  - play first returns to the page the audio is on
 */
class ReaderViewModel(app: Application) : AndroidViewModel(app) {

    val reader = AudioReader(app)

    private val _book = MutableStateFlow<ParsedBook?>(null)
    val book: StateFlow<ParsedBook?> = _book.asStateFlow()

    /** The first sentence of the page on screen. */
    private val _viewSentenceId = MutableStateFlow(0)
    val viewSentenceId: StateFlow<Int> = _viewSentenceId.asStateFlow()

    /** False while the reader is browsing away from the voice. */
    private val _followingAudio = MutableStateFlow(true)
    val followingAudio: StateFlow<Boolean> = _followingAudio.asStateFlow()

    init {
        viewModelScope.launch {
            val loaded = withContext(Dispatchers.IO) { Corpus.load(app) }
            _book.value = loaded
            reader.attach(loaded)
            _viewSentenceId.value = reader.currentSentenceId.value

            // The view follows the voice while it is following it. Collected
            // here rather than read from the composable, so nothing depends on
            // a recomposition happening for some other reason.
            reader.currentSentenceId.collect { id ->
                if (_followingAudio.value && _viewSentenceId.value != id) {
                    _viewSentenceId.value = id
                }
            }
        }
    }

    // MARK: Interactions

    /** The finger moved the page. The audio keeps going wherever it was. */
    fun browsed(toSentence: Int, holdsAudio: Boolean) {
        _viewSentenceId.value = toSentence
        _followingAudio.value = holdsAudio
    }

    /** A tap in the running text moves the audio to that sentence. */
    fun tapped(sentenceId: Int) {
        reader.seek(sentenceId)
        _viewSentenceId.value = sentenceId
        _followingAudio.value = true
    }

    /** Play returns to the page the audio is on before it resumes. */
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

    /** From the chapter overview. */
    fun jump(toSentence: Int) {
        reader.seek(toSentence)
        _viewSentenceId.value = toSentence
        _followingAudio.value = true
    }

    override fun onCleared() {
        reader.release()
        super.onCleared()
    }
}
