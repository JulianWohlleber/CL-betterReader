package com.julianwohlleber.betterreader.eink

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Keeping the panel clean.
 *
 * Electronic paper updates in two ways. A **partial refresh** rewrites only the
 * pixels that changed and is fast and quiet, but it leaves a little of the old
 * image behind each time; enough of them in a row and the page carries a faint
 * record of everything that has been on it. A **full refresh** drives the whole
 * panel through black and white and clears that, at the cost of a visible flash
 * of a few hundred milliseconds.
 *
 * Android has no portable API for either — the controller decides, and the
 * vendor SDKs that do expose it (Onyx, for one) are per-manufacturer. What *is*
 * portable is that a controller watching for large changes will do a full
 * refresh when the whole screen changes at once. So a flash is asked for by
 * drawing one all-black frame over everything and taking it away again.
 *
 * **This is the one thing in the build that is reasoned rather than measured.**
 * Whether the Kompakt's controller responds to it, and how many partial
 * refreshes it takes before ghosting is visible, can only be seen on the device
 * — so the interval is a setting, `0` turns it off entirely, and the self-test
 * screen has a button that flashes on demand. Read it off the screen and set
 * the number; do not take 12 as a measurement.
 *
 * Everything that redraws the reading page counts as one partial refresh: a
 * page turn, a sentence marker moving, a word marker moving. That is why the
 * sentence marker is the default and the word marker is optional — at a word
 * every few hundred milliseconds the counter reaches the interval in seconds,
 * while a sentence marker reaches it in a minute or two.
 */
class Panel(
    initialEvery: Int = DEFAULT_EVERY,
    /**
     * Where the black frame is timed.
     *
     * It has to be a scope of the panel's own. The first version let the page
     * do the waiting — count, go black, `delay`, come back — inside the same
     * `LaunchedEffect` that noticed the redraw. That effect is keyed on the
     * sentence being spoken, so the next sentence cancelled it mid-delay, the
     * frame never came down, and the screen stayed black for good. Reading
     * aloud reached it in about a minute. Found on the device, not by reading.
     */
    private val scope: CoroutineScope =
        CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) {

    private val _flashing = MutableStateFlow(false)

    /** True while the all-black frame is up. The page draws nothing under it. */
    val flashing: StateFlow<Boolean> = _flashing.asStateFlow()

    private val _partials = MutableStateFlow(0)

    /** Partial refreshes since the last flash — shown in the self-test. */
    val partials: StateFlow<Int> = _partials.asStateFlow()

    /** Flash after this many partial refreshes. 0 never flashes. */
    var every: Int = initialEvery

    private var job: Job? = null

    /**
     * Count one redraw of the page, and flash if enough have gone by.
     *
     * The caller says only that something was redrawn. How long the frame
     * stays up, and whether it is time for one at all, is this class's
     * business — which is the whole point of it being here and not in a
     * composable.
     */
    fun noteRedraw() {
        if (_flashing.value) return
        val n = _partials.value + 1
        _partials.value = n
        if (every > 0 && n >= every) flashNow()
    }

    /** Ask for a full refresh now: the black frame, and its end. */
    fun flashNow() {
        if (_flashing.value) return
        Log.i(TAG, "full refresh after ${_partials.value} partial refreshes")
        _flashing.value = true
        job?.cancel()
        job = scope.launch {
            delay(FLASH_MS)
            _flashing.value = false
            _partials.value = 0
        }
    }

    companion object {
        private const val TAG = "PaperPanel"

        /**
         * Not a measurement. Twelve sentence markers is roughly a minute of
         * reading, which is the point at which a flash is least likely to be in
         * the way and most likely to still be needed. Change it from what the
         * device shows.
         */
        const val DEFAULT_EVERY = 12

        /**
         * How long the black frame stays up.
         *
         * Long enough that a controller doing its own full update has started
         * one, short enough not to read as a fault. Also reasoned, not measured.
         */
        const val FLASH_MS = 140L
    }
}
