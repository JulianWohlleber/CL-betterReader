package com.julianwohlleber.betterreader.audio

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.julianwohlleber.betterreader.data.ParsedBook
import com.julianwohlleber.betterreader.data.BookSpec
import com.julianwohlleber.betterreader.data.Shelf
import com.julianwohlleber.betterreader.data.VoiceAssets
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException

/**
 * Reads the book aloud with a neural voice running on the phone.
 *
 * One sentence is one synthesised clip, so the sentence index *is* the audio
 * position: tapping, resuming and follow-the-audio cannot drift.
 *
 * Keeping that true without making you wait is the whole job of this class, and
 * every rule below was paid for once already on the iOS build:
 *
 *  - Several sentences are synthesised **ahead** of the one you hear, not one,
 *    so a short sentence followed by a long one cannot outrun the engine.
 *  - A sentence already being synthesised is never started a second time.
 *    Awaiting the request in flight instead of issuing a new one is what
 *    removes the stall at a sentence boundary: the engine is serial, so a
 *    duplicate request queues behind the original and then repeats all of its
 *    work — the wait doubles exactly where it was already audible.
 *  - Clips are handed to the player *before* the one ahead of them ends, so
 *    there is no stop-and-start to hear. [SpeechPlayer] holds a single
 *    AudioTrack that is never stopped between sentences.
 *  - A tap cancels look-ahead work outside its reach, so the sentence you asked
 *    for gets the engine instead of queueing behind text you left.
 *  - Clips are keyed by sentence, model, voice and speed: one made before a
 *    settings change must never be replayed after it.
 *
 * State is published as [StateFlow]s rather than through one observable object,
 * so the page that follows the word marker is the only thing recomposed when
 * the marker moves. On iOS the equivalent mistake — a view reading the word
 * range through an object it did not observe — meant the marker reached the
 * screen only when some *other* value happened to change.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AudioReader(context: Context) {

    private val app = context.applicationContext
    private val prefs: SharedPreferences =
        app.getSharedPreferences(STORE, Context.MODE_PRIVATE)

    /**
     * Set when the reading was stopped by something else wanting the speaker,
     * and only then. It is what tells a regained focus that it may start the
     * voice again — and it is cleared by every explicit [play], [pause] and
     * [stop], so a listener who presses pause during a phone call does not
     * find the book reading itself when the call ends.
     */
    private var pausedByFocus = false

    private val focus = AudioFocus(
        app,
        onLoss = { permanent ->
            val wasReading = _isPlaying.value
            if (wasReading) pauseHere()
            // Nothing follows a permanent loss, so there is nothing to arm.
            pausedByFocus = wasReading && !permanent
        },
        onGain = {
            if (pausedByFocus) {
                pausedByFocus = false
                play()
            }
        },
    )

    /** State lives here; every mutation happens on this dispatcher. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /**
     * The engine, serialised.
     *
     * sherpa-onnx is not re-entrant and one synthesis saturates the cores it is
     * given anyway, so requests queue here one at a time. A cancelled
     * look-ahead therefore drops out *before* it takes the engine, which is the
     * point of checking cancellation inside this context rather than at the
     * call site.
     */
    private val synth = Dispatchers.Default.limitedParallelism(1)

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val _isPaused = MutableStateFlow(false)
    val isPaused: StateFlow<Boolean> = _isPaused.asStateFlow()

    /** True while a sentence is being synthesised and there is nothing to hear. */
    private val _isPreparing = MutableStateFlow(false)
    val isPreparing: StateFlow<Boolean> = _isPreparing.asStateFlow()

    /** True while the model is being extracted or loaded. */
    private val _isLoadingModel = MutableStateFlow(false)
    val isLoadingModel: StateFlow<Boolean> = _isLoadingModel.asStateFlow()

    private val _loadProgress = MutableStateFlow(0f)
    val loadProgress: StateFlow<Float> = _loadProgress.asStateFlow()

    private val _currentSentenceId = MutableStateFlow(0)
    val currentSentenceId: StateFlow<Int> = _currentSentenceId.asStateFlow()

    /** Character range inside the current sentence, or null. */
    private val _currentWordRange = MutableStateFlow<IntRange?>(null)
    val currentWordRange: StateFlow<IntRange?> = _currentWordRange.asStateFlow()

    private val _engineError = MutableStateFlow<String?>(null)
    val engineError: StateFlow<String?> = _engineError.asStateFlow()

    private val _rate = MutableStateFlow(prefs.getFloat(KEY_RATE, 1.0f))
    val rate: StateFlow<Float> = _rate.asStateFlow()

    private val _voice = MutableStateFlow(Voice.from(prefs.getString(KEY_VOICE, null)))
    val voice: StateFlow<Voice> = _voice.asStateFlow()

    private val _model = MutableStateFlow(ModelSpec.named(prefs.getString(KEY_MODEL, null)))
    val model: StateFlow<ModelSpec> = _model.asStateFlow()

    private val player = SpeechPlayer()
    private var engine: SpeechEngine? = null
    private var engineJob: Deferred<SpeechEngine>? = null
    private var book: ParsedBook? = null

    /**
     * Which book is open. The reading position is kept per book — a shelf with
     * one shared position would drop you into the middle of Faust because you
     * were there in another book.
     */
    private var spec: BookSpec = Shelf.first

    /** Voice and speed belong in the key, as does the model. */
    private data class ClipKey(
        val sentenceId: Int,
        val model: String,
        val voice: Voice,
        /** Hundredths, so float rounding cannot miss a cache hit. */
        val speed: Int,
    )

    private val clips = HashMap<ClipKey, Clip>()
    private val inFlight = HashMap<ClipKey, Deferred<Clip>>()
    private val timings = HashMap<Int, List<WordTiming>>()

    /** The next sentence to hand to the player. */
    private var nextToEnqueue = 0

    /**
     * True while this run has not handed anything to the player yet.
     *
     * The look-ahead only helps once it *is* ahead. Starting from silence with
     * a single clip ready hands over, say, two seconds of audio whose successor
     * needs three seconds to make, and the track runs dry at the very first
     * boundary — the one gap a reader hears every single time they press play.
     * So the first clip is held back until the one after it exists.
     */
    private var coldStart = false
    private var ticker: Job? = null

    init {
        player.onClipStarted = { id -> scope.launch { clipStarted(id) } }
        player.onDrained = { scope.launch { drained() } }
    }

    val isBusy: Boolean get() = _isPlaying.value || _isPaused.value

    /**
     * How many times the audio track has run dry. Zero across a run of
     * sentences is the hardware's own statement that the reading was gapless.
     */
    val underrunCount: Int get() = player.underrunCount

    /**
     * Open a book.
     *
     * [model] is passed in rather than chosen here because which voice can read
     * which book is a property of the book's language, and the shelf knows it:
     * a German book read by an English-only model is the failure this whole
     * version exists to remove. Setting it here, before the engine is built,
     * avoids the release-and-reload that [setModel] has to do.
     */
    fun attach(book: ParsedBook, spec: BookSpec = Shelf.first, model: ModelSpec? = null) {
        this.book = book
        this.spec = spec
        if (model != null && model != _model.value) {
            _model.value = model
            prefs.edit().putString(KEY_MODEL, model.key).apply()
        }
        _currentSentenceId.value = prefs.getInt(positionKey(), 0)
            .coerceIn(0, (book.sentenceCount - 1).coerceAtLeast(0))
        nextToEnqueue = _currentSentenceId.value

        val missing = VoiceAssets.missing(app, _model.value)
        if (missing.isNotEmpty()) {
            _engineError.value =
                "Voice model missing from the app: ${missing.joinToString(", ")}. " +
                    "Run android/tools/fetch-voice.sh and rebuild."
            return
        }
        // Build the engine and the first clip now, so the first tap on Play does
        // not have to wait for the weights to load.
        scope.launch {
            runCatching { ready() }
            synthesize(_currentSentenceId.value)
        }
    }

    // MARK: - Settings

    fun setRate(value: Float) {
        val clamped = value.coerceIn(0.5f, 2.0f)
        if (clamped == _rate.value) return
        _rate.value = clamped
        prefs.edit().putFloat(KEY_RATE, clamped).apply()
        // Clips are keyed by speed, so nothing stale is reused. Work in flight
        // carries the old speed: drop it and synthesise again.
        cancelAllPending()
        pump()
    }

    fun setVoice(value: Voice) {
        if (value == _voice.value) return
        _voice.value = value
        prefs.edit().putString(KEY_VOICE, value.name).apply()
        cancelAllPending()
        if (isBusy) start(_currentSentenceId.value)
    }

    /**
     * Switch engine. The model has to be extracted and loaded, which takes
     * seconds, so everything in flight is dropped and the reader goes quiet
     * until it is ready.
     */
    fun setModel(value: ModelSpec) {
        if (value == _model.value) return
        val wasPlaying = _isPlaying.value
        stop()
        cancelAllPending()
        clips.clear()
        timings.clear()
        _model.value = value
        prefs.edit().putString(KEY_MODEL, value.key).apply()

        val previous = engine
        engine = null
        engineJob = null
        scope.launch {
            withContext(synth) { previous?.release() }
            runCatching { ready() }
                .onFailure { _engineError.value = it.message }
            if (wasPlaying) start(_currentSentenceId.value) else synthesize(_currentSentenceId.value)
        }
    }

    // MARK: - Transport

    fun play() {
        if (book == null) return
        // Refused focus means something else is being listened to. Starting
        // anyway would put two voices on one speaker.
        if (!focus.take()) return
        pausedByFocus = false
        if (_isPaused.value) {
            player.resume()
            _isPaused.value = false
            _isPlaying.value = true
            startTicking()
            return
        }
        if (_isPlaying.value) return
        start(_currentSentenceId.value)
    }

    /** A listener pressing pause. Outranks any pending resume. */
    fun pause() {
        pausedByFocus = false
        pauseHere()
    }

    /**
     * Stop the voice where it stands, without saying who asked for it.
     *
     * Focus is deliberately **not** given back: a short interruption ends with
     * the focus returning to this app, and an app that has handed it away
     * never hears about it.
     */
    private fun pauseHere() {
        if (!_isPlaying.value) return
        player.pause()
        ticker?.cancel()
        ticker = null
        _isPaused.value = true
        _isPlaying.value = false
    }

    fun stop() {
        pausedByFocus = false
        focus.give()
        cancelAllPending()
        coldStart = false
        player.reset()
        ticker?.cancel()
        ticker = null
        _isPlaying.value = false
        _isPaused.value = false
        _isPreparing.value = false
        _currentWordRange.value = null
    }

    fun togglePlayPause() {
        if (_isPlaying.value) pause() else play()
    }

    /** Move the audio position. If it was playing or paused, it continues there. */
    fun seek(sentenceId: Int) {
        val book = book ?: return
        val target = sentenceId.coerceIn(0, (book.sentenceCount - 1).coerceAtLeast(0))
        val wasActive = isBusy

        // Whatever was being prepared for the place you left is in the way now.
        cancelPendingOutsideReachOf(target)

        if (wasActive) {
            start(target)
        } else {
            player.reset()
            _currentSentenceId.value = target
            _currentWordRange.value = null
            nextToEnqueue = target
            _isPlaying.value = false
            _isPaused.value = false
            persistPosition()
            // Warm the sentence you tapped, so pressing Play is immediate.
            scope.launch { synthesize(target) }
        }
    }

    fun stepSentence(forward: Boolean) {
        seek(_currentSentenceId.value + if (forward) 1 else -1)
    }

    /** Begin speaking at [id], from silence. */
    private fun start(id: Int) {
        player.reset()
        nextToEnqueue = id
        _currentSentenceId.value = id
        _currentWordRange.value = null
        persistPosition()
        _isPaused.value = false
        _isPlaying.value = true
        coldStart = true
        _isPreparing.value = true
        startTicking()
        pump()
    }

    // MARK: - Keeping the player fed

    private fun key(sentenceId: Int) = ClipKey(
        sentenceId = sentenceId,
        model = _model.value.key,
        voice = _voice.value,
        speed = (_rate.value * 100).toInt(),
    )

    /**
     * The one place playback moves forward.
     *
     * Called when playback starts, when a sentence ends, and whenever a
     * synthesis finishes. Clips are only ever handed over in order.
     */
    private fun pump() {
        val book = book ?: return
        if (!_isPlaying.value && !_isPreparing.value) return

        // Starting from silence, hold the first clip back until its successor
        // is ready too; see `coldStart`. The spinner on the transport is
        // already showing while this waits.
        if (coldStart && player.queuedCount == 0) {
            val secondId = nextToEnqueue + 1
            val haveFirst = clips[key(nextToEnqueue)] != null
            val haveSecond = secondId >= book.sentenceCount || clips[key(secondId)] != null
            if (!haveFirst || !haveSecond) {
                val first = nextToEnqueue
                scope.launch { synthesize(first) }
                if (secondId < book.sentenceCount) scope.launch { synthesize(secondId) }
                return
            }
            coldStart = false
        }

        while (player.queuedCount < QUEUE_DEPTH && nextToEnqueue < book.sentenceCount) {
            val clip = clips[key(nextToEnqueue)]
            if (clip == null) {
                // Not ready yet; pump() runs again when it is.
                val id = nextToEnqueue
                scope.launch { synthesize(id) }
                break
            }
            // A clip served from the cache must still carry a word plan, or the
            // marker would have nothing to follow and simply never appear.
            if (timings[nextToEnqueue] == null) {
                book.sentence(nextToEnqueue)?.let { sentence ->
                    timings[nextToEnqueue] =
                        WordTimings.plan(sentence.text, clip.speechStart, clip.speechEnd)
                }
            }
            player.enqueue(clip, nextToEnqueue)
            nextToEnqueue += 1
        }

        // Keep the run after that warm.
        if (nextToEnqueue < book.sentenceCount) {
            val upper = (nextToEnqueue + LOOK_AHEAD).coerceAtMost(book.sentenceCount)
            for (id in nextToEnqueue until upper) scope.launch { synthesize(id) }
        }
        evictDistantClips()
    }

    /**
     * Start synthesising one sentence, unless it is already made or already
     * being made. **The second half of that sentence is the important one.**
     */
    private suspend fun synthesize(sentenceId: Int) {
        val book = book ?: return
        val sentence = book.sentence(sentenceId) ?: return
        val clipKey = key(sentenceId)
        if (clips.containsKey(clipKey)) return

        // Join the request in flight instead of issuing a second one. A
        // duplicate would queue behind the original on the serial engine and
        // then repeat all of its work — this is the stutter at the sentence
        // boundary, and this one line is what prevents it.
        inFlight[clipKey]?.let { existing ->
            runCatching { existing.await() }
            return
        }

        val text = sentence.text
        val chosen = clipKey.voice
        val speed = _rate.value

        val work = scope.async {
            val engine = ready()
            withContext(synth) {
                // Checked here, on the engine's own dispatcher, rather than by
                // the caller: a look-ahead a tap has made pointless must drop
                // out before it takes the engine.
                currentCoroutineContextEnsureActive()
                engine.speak(text, chosen, speed)
            }
        }
        inFlight[clipKey] = work

        val outcome = runCatching { work.await() }
        if (inFlight[clipKey] === work) inFlight.remove(clipKey)

        outcome
            .onSuccess { clip ->
                clips[clipKey] = clip
                timings[sentenceId] = WordTimings.plan(text, clip.speechStart, clip.speechEnd)
                pump()
            }
            .onFailure { error ->
                // A cancelled look-ahead is routine, not a fault to report.
                if (error is CancellationException) return@onFailure
                Log.w(TAG, "synthesis of sentence $sentenceId failed", error)
                _engineError.value = error.message ?: error::class.java.simpleName
                // Nothing will arrive for the sentence being waited on, so the
                // transport must not sit there claiming to play.
                if (player.queuedCount == 0 && sentenceId == nextToEnqueue) stop()
            }
    }

    /** Extract and load the model once, and let every caller await the same work. */
    private suspend fun ready(): SpeechEngine {
        engine?.let { return it }
        engineJob?.let { return it.await() }

        val spec = _model.value
        val job = scope.async {
            _isLoadingModel.value = true
            _loadProgress.value = 0f
            try {
                withContext(Dispatchers.IO) {
                    VoiceAssets.prepare(app, spec) { fraction ->
                        _loadProgress.value = fraction
                    }
                }.let { root ->
                    withContext(synth) {
                        SpeechEngine(spec, root).also { it.prepare() }
                    }
                }
            } finally {
                _isLoadingModel.value = false
            }
        }
        engineJob = job
        return try {
            job.await().also { engine = it }
        } catch (error: Throwable) {
            engineJob = null
            throw error
        }
    }

    private fun clipStarted(sentenceId: Int) {
        // The voice audition rides the same player under id -1; it must not be
        // mistaken for a reading position.
        if (sentenceId < 0) return
        // The underrun count is the hardware's own answer to "was that
        // gapless": it only moves when the track ran dry waiting for the next
        // sentence. Logged at every boundary so a stall can be found without
        // anyone having to hear it.
        Log.d(
            TAG,
            "sentence $sentenceId starts, queued=${player.queuedCount} " +
                "underruns=${player.underrunCount}",
        )
        _isPreparing.value = false
        _engineError.value = null
        _currentSentenceId.value = sentenceId
        _currentWordRange.value = null
        persistPosition()
        pump()
    }

    private fun drained() {
        val book = book ?: return
        if (!_isPlaying.value && !_isPreparing.value) return
        if (nextToEnqueue >= book.sentenceCount) {
            stop()                      // the book, or this run, is finished
            return
        }
        // Synthesis could not keep up. Put the clock back and carry on as soon
        // as the clips land; the look-ahead makes this rare. Treated as a cold
        // start, so it waits for two clips rather than restarting into the
        // same shortfall it just hit.
        _isPreparing.value = true
        coldStart = true
        player.reset()
        pump()
    }

    // MARK: - Housekeeping of the buffer

    private fun cancelAllPending() {
        for ((_, task) in inFlight) task.cancel()
        inFlight.clear()
    }

    private fun cancelPendingOutsideReachOf(sentenceId: Int) {
        val reach = (sentenceId - 1)..(sentenceId + LOOK_AHEAD + QUEUE_DEPTH)
        val doomed = inFlight.filterKeys { it.sentenceId !in reach }
        for ((key, task) in doomed) {
            task.cancel()
            inFlight.remove(key)
        }
    }

    /**
     * Clips are large — seven seconds of 44.1 kHz float is 1.2 MB. Keep the
     * ones around the reading position, at the current model, voice and speed,
     * and drop the rest.
     */
    private fun evictDistantClips() {
        val here = key(_currentSentenceId.value)
        val reach = (_currentSentenceId.value - 1)..(_currentSentenceId.value + LOOK_AHEAD + QUEUE_DEPTH)
        clips.keys.retainAll { k ->
            k.sentenceId in reach && k.model == here.model &&
                k.voice == here.voice && k.speed == here.speed
        }
        timings.keys.retainAll { it in reach }
    }

    // MARK: - The word marker

    private fun startTicking() {
        ticker?.cancel()
        ticker = scope.launch {
            while (true) {
                if (_isPlaying.value) {
                    // Read the plan for the sentence the hardware is actually
                    // sounding, not the one last announced: the two differ for
                    // one frame at a boundary, and that is exactly when the
                    // marker would otherwise jump to the wrong line.
                    val sounding = player.soundingSentence ?: _currentSentenceId.value
                    val plan = timings[sounding].orEmpty()
                    val word = WordTimings.markerSpan(player.elapsed, plan)
                    // Publishing only on a change keeps the page from being
                    // re-laid-out thirty times a second for the same word.
                    if (word != _currentWordRange.value) _currentWordRange.value = word
                }
                delay(33)
            }
        }
    }

    // MARK: - Housekeeping

    private fun positionKey() = "$KEY_POSITION.${spec.id}"

    private fun persistPosition() {
        prefs.edit().putInt(positionKey(), _currentSentenceId.value).apply()
    }

    /** Where the reader left this book, without opening it. */
    fun savedPosition(of: BookSpec): Int = prefs.getInt("$KEY_POSITION.${of.id}", 0)

    /** Speak a short line in a voice so it can be auditioned before choosing. */
    fun preview(voice: Voice) {
        if (isBusy) return
        scope.launch {
            val clip = runCatching {
                val engine = ready()
                withContext(synth) { engine.speak(Voice.SAMPLE, voice, _rate.value) }
            }.getOrNull() ?: return@launch
            if (isBusy) return@launch
            player.reset()
            player.enqueue(clip, -1)
        }
    }

    fun release() {
        stop()
        player.release()
        val previous = engine
        engine = null
        CoroutineScope(Dispatchers.Default).launch { previous?.release() }
        scope.cancel()
    }

    companion object {
        /** Drop the place kept for a text that has left the device. */
        fun forgetPosition(context: Context, of: BookSpec) {
            context.getSharedPreferences(STORE, Context.MODE_PRIVATE)
                .edit().remove("$KEY_POSITION.${of.id}").apply()
        }

        const val TAG = "BetterReader"
        // Names from before the app was called betterReader. They stay: a phone
        // holds its reading positions under them.
        const val STORE = "acim.audio"
        const val KEY_RATE = "acim.audioRate"
        const val KEY_VOICE = "acim.audioVoice"
        const val KEY_MODEL = "acim.audioModel"
        const val KEY_POSITION = "acim.lastPosition"

        /**
         * How many sentences are kept synthesised beyond the ones already handed
         * to the player. Three carries a run of short sentences; more would tie
         * the engine up on text a tap is about to make irrelevant.
         */
        const val LOOK_AHEAD = 3

        /**
         * How many clips sit in the player at once. Two is all it takes to
         * bridge a sentence boundary.
         */
        const val QUEUE_DEPTH = 2
    }
}

/** `ensureActive` on the coroutine running this call. */
private suspend fun currentCoroutineContextEnsureActive() {
    kotlinx.coroutines.currentCoroutineContext().ensureActive()
}
