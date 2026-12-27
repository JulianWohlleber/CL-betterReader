package com.julianwohlleber.betterreader.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import java.util.concurrent.LinkedBlockingDeque
import kotlin.concurrent.thread

/**
 * Plays synthesised clips one after another without a hole between them.
 *
 * The naive player holds a single clip: to speak the next sentence it stops the
 * track, waits for the clip, and starts again. That stop-and-start is audible at
 * every sentence boundary, even when the next clip is ready. So the track is a
 * single `MODE_STREAM` AudioTrack that is never stopped between sentences: a
 * writer thread pushes the next sentence's samples into the track's buffer
 * *while the one before it is still sounding*, and the hardware simply plays on
 * through the join.
 *
 * The track's own frame counter is the single source of truth for the reading
 * position. Every clip handed over is recorded with the frame it starts at, so
 * "which sentence is sounding" and "how far into it" are both read off
 * [AudioTrack.getPlaybackHeadPosition] rather than guessed from wall-clock time.
 * Nothing can drift, because nothing is counted twice.
 */
class SpeechPlayer {

    private class Entry(val sentenceId: Int, val startFrame: Long, val frames: Int) {
        val endFrame: Long get() = startFrame + frames
    }

    private val main = Handler(Looper.getMainLooper())
    private val lock = Any()

    private var track: AudioTrack? = null
    private var trackRate = 0

    /** Clips handed over and not finished playing; the first one is sounding. */
    private val queue = ArrayDeque<Entry>()

    /** Samples accepted and not yet pushed into the track. */
    private val pending = LinkedBlockingDeque<Pair<Int, FloatArray>>()

    /** Where the next accepted clip will begin, on the track's own timeline. */
    private var framesAccepted = 0L

    /**
     * Bumped by every reset, so a write still in progress and a poll still in
     * flight cannot be mistaken for ones belonging to the current run.
     */
    private var generation = 0

    private var writer: Thread? = null
    private var poller: Thread? = null
    private var running = true

    private var announcedSentence: Int? = null
    private var sawAnything = false
    private var paused = false

    /** The clip that was sounding ended and the next queued one took over. */
    var onClipStarted: ((Int) -> Unit)? = null

    /** Everything handed over has been played and nothing follows. */
    var onDrained: (() -> Unit)? = null

    val queuedCount: Int get() = synchronized(lock) { queue.size }

    // MARK: - Scheduling

    /**
     * Hand one sentence over. Safe to call while another is sounding — that is
     * the whole point of it.
     */
    fun enqueue(clip: Clip, sentenceId: Int) {
        val samples = clip.samples.copyOf()
        fadeEdges(samples, clip.sampleRate)

        synchronized(lock) {
            ensureTrack(clip.sampleRate)
            queue.addLast(Entry(sentenceId, framesAccepted, samples.size))
            framesAccepted += samples.size
            pending.addLast(sentenceId to samples)
            sawAnything = true
            if (!paused) track?.play()
        }
        ensureThreads()
    }

    /** Throw everything handed over away and put the clock back to zero. */
    fun reset() {
        synchronized(lock) {
            generation++
            pending.clear()
            queue.clear()
            framesAccepted = 0
            announcedSentence = null
            sawAnything = false
            paused = false
            track?.let {
                runCatching { it.pause() }
                // Legal only while paused or stopped, and it is what puts
                // getPlaybackHeadPosition back to zero — which is why the
                // bookkeeping above resets to zero with it.
                runCatching { it.flush() }
            }
        }
    }

    fun pause() {
        synchronized(lock) {
            paused = true
            runCatching { track?.pause() }
        }
    }

    fun resume() {
        synchronized(lock) {
            paused = false
            runCatching { track?.play() }
        }
    }

    /**
     * How many times the track has run dry since it was created.
     *
     * This is the measurement for "no gaps": if the writer thread ever fails to
     * get the next sentence into the buffer before the one before it ends, the
     * hardware reports an underrun. A run of sentences that leaves this at zero
     * was gapless, and no listening is required to know it.
     */
    val underrunCount: Int
        get() = synchronized(lock) { track?.underrunCount ?: 0 }

    /** Seconds into the clip being heard. */
    val elapsed: Double
        get() = synchronized(lock) {
            val entry = queue.firstOrNull() ?: return 0.0
            val rate = trackRate
            if (rate <= 0) return 0.0
            ((headFrame() - entry.startFrame).coerceAtLeast(0L)).toDouble() / rate
        }

    /** The sentence actually sounding right now, or null when silent. */
    val soundingSentence: Int?
        get() = synchronized(lock) { queue.firstOrNull()?.sentenceId }

    fun release() {
        running = false
        writer?.interrupt()
        poller?.interrupt()
        synchronized(lock) {
            runCatching { track?.pause() }
            runCatching { track?.flush() }
            runCatching { track?.release() }
            track = null
        }
    }

    // MARK: - The track

    /** Must be called holding [lock]. */
    private fun ensureTrack(sampleRate: Int) {
        val existing = track
        if (existing != null && trackRate == sampleRate) return
        existing?.let {
            runCatching { it.pause() }
            runCatching { it.flush() }
            runCatching { it.release() }
        }

        // A second of float samples. It only has to be longer than the writer
        // thread's wake-up latency: the writer keeps pushing as space frees, so
        // the join between two sentences is already in the buffer well before
        // the first one runs out.
        val bytesPerFrame = 4
        val minimum = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_FLOAT,
        ).coerceAtLeast(bytesPerFrame * 2048)
        val size = maxOf(minimum * 4, sampleRate * bytesPerFrame)

        track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    // Spoken word: the system ducks music and routes it the way
                    // it routes an audiobook rather than a notification.
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(size)
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_NONE)
            .build()
        trackRate = sampleRate
    }

    /**
     * Frames played since the last reset. The counter is a 32-bit frame count,
     * so it is read unsigned: it would otherwise go negative after about 24
     * hours of continuous reading.
     */
    private fun headFrame(): Long {
        val current = track ?: return 0
        return current.playbackHeadPosition.toLong() and 0xFFFF_FFFFL
    }

    // MARK: - Threads

    private fun ensureThreads() {
        if (writer == null) {
            writer = thread(name = "reader-audio-writer", isDaemon = true) { writeLoop() }
        }
        if (poller == null) {
            poller = thread(name = "reader-audio-clock", isDaemon = true) { pollLoop() }
        }
    }

    /**
     * Pushes samples into the track as fast as it will take them.
     *
     * Writes are non-blocking on purpose: a blocking write into a paused track
     * never returns, and a seek has to be able to abandon the clip being
     * written. So the loop pushes what fits, sleeps, and checks the generation
     * each time round.
     */
    private fun writeLoop() {
        while (running) {
            val item = try {
                pending.pollFirst(200, java.util.concurrent.TimeUnit.MILLISECONDS)
            } catch (stop: InterruptedException) {
                return
            } ?: continue

            val mine = synchronized(lock) { generation }
            val samples = item.second
            var offset = 0
            while (running && offset < samples.size) {
                // A seek bumps the generation; the clip being written belongs
                // to the place the reader has left, so abandon it.
                val destination = synchronized(lock) {
                    if (generation != mine) null else track
                } ?: break
                val written = runCatching {
                    destination.write(
                        samples, offset, samples.size - offset,
                        AudioTrack.WRITE_NON_BLOCKING,
                    )
                }.getOrDefault(0)
                if (written > 0) {
                    offset += written
                } else {
                    // Buffer full, or paused. Either way: wait and try again.
                    try {
                        Thread.sleep(5)
                    } catch (stop: InterruptedException) {
                        return
                    }
                }
            }
        }
    }

    /**
     * Turns the track's frame counter into the two events the reader needs.
     *
     * Deriving them from the sample clock rather than from write-completion
     * callbacks means the position the marker follows and the position that
     * advances the queue are the same number, read from the hardware.
     */
    private fun pollLoop() {
        while (running) {
            try {
                Thread.sleep(16)
            } catch (stop: InterruptedException) {
                return
            }

            var started: Int? = null
            var drained = false
            synchronized(lock) {
                if (track == null) return@synchronized
                val head = headFrame()
                while (queue.isNotEmpty() && head >= queue.first().endFrame) {
                    queue.removeFirst()
                }
                val front = queue.firstOrNull()
                if (front == null) {
                    if (sawAnything && pending.isEmpty() && announcedSentence != null) {
                        announcedSentence = null
                        drained = true
                    }
                } else if (front.sentenceId != announcedSentence) {
                    announcedSentence = front.sentenceId
                    started = front.sentenceId
                }
            }

            started?.let { id -> main.post { onClipStarted?.invoke(id) } }
            if (drained) main.post { onDrained?.invoke() }
        }
    }

    private companion object {
        /**
         * A clip that starts or stops on a non-zero sample clicks. Ramping a few
         * milliseconds at each end removes the click between sentences.
         */
        fun fadeEdges(samples: FloatArray, sampleRate: Int) {
            val ramp = minOf((sampleRate * 0.008).toInt(), samples.size / 2)
            if (ramp <= 1) return
            for (i in 0 until ramp) {
                val gain = i.toFloat() / ramp
                samples[i] *= gain
                samples[samples.size - 1 - i] *= gain
            }
        }
    }
}
