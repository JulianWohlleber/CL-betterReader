package com.julianwohlleber.betterreader.eink

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * What the rest of the phone is allowed to know about the reading.
 *
 * The voice belongs to [com.julianwohlleber.betterreader.audio.AudioReader],
 * which lives in the view model and dies with the screen. Android's media
 * controls are the other way round: the shade, a headset button, a car stereo
 * and the lock screen all ask a *service*, and they ask whether or not a screen
 * is on. This object is the one place the two meet. The model publishes what is
 * being read and the four verbs that steer it; [PlaybackService] reads them.
 * Nothing else writes here.
 *
 * It deliberately does not hand over the reader itself. The media controls can
 * express four verbs, and giving a service the whole engine would tie the
 * notification's lifetime to 63 MB of model weights.
 */
object NowPlaying {

    /** What the media controls may do. */
    data class Controls(
        val play: () -> Unit,
        val pause: () -> Unit,
        val nextChapter: () -> Unit,
        val previousChapter: () -> Unit,
    )

    /** What the media controls show. */
    data class State(
        /** The chapter, worded as the page's own status line words it. */
        val heading: String,
        val book: String,
        val author: String,
        val playing: Boolean,
    )

    @Volatile
    var controls: Controls? = null

    private val _state = MutableStateFlow<State?>(null)

    /** Null while no book is open. The service takes that as its notice. */
    val state: StateFlow<State?> = _state.asStateFlow()

    fun show(state: State) {
        _state.value = state
    }

    /** No book is open. The service takes the notification down. */
    fun hide() {
        _state.value = null
    }

    /**
     * The model that owned the verbs is gone.
     *
     * Kept apart from [hide] on purpose: closing a book must not drop the
     * controls, or the next book opened would publish a notification whose
     * buttons do nothing.
     */
    fun release() {
        _state.value = null
        controls = null
    }
}
