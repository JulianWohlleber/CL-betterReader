package com.julianwohlleber.betterreader.audio

import android.util.Log
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import java.io.File
import kotlin.math.max
import kotlin.math.min

/**
 * Wraps the sherpa-onnx offline TTS API around one neural voice.
 *
 * Loading a model costs real time and tens of megabytes of weights, so the
 * handle is created once and every synthesis goes through it. The engine is
 * single-threaded internally: callers must serialise their calls, which
 * [AudioReader] does by confining them to one dispatcher.
 *
 * That serialisation is also why a sentence must never be requested twice — a
 * duplicate queues behind the original and then repeats all of its work, which
 * is exactly what you hear as a stutter at a sentence boundary. Joining the
 * request already in flight is [AudioReader]'s job, not this class's.
 */
class SpeechEngine(
    val spec: ModelSpec,
    private val root: File,
    private val threads: Int = threadCount(),
    /** Turns on sherpa's own native diagnostics, which go to logcat. */
    private val debug: Boolean = false,
) {

    class Failure(message: String, cause: Throwable? = null) : Exception(message, cause)

    private var tts: OfflineTts? = null

    val sampleRate: Int get() = prepare().sampleRate()

    /** Build the engine. Safe to call repeatedly; only the first call works. */
    fun prepare(): OfflineTts {
        tts?.let { return it }

        val started = System.nanoTime()
        val created = try {
            OfflineTts(assetManager = null, config = spec.config(root, threads, debug))
        } catch (error: Throwable) {
            throw Failure("The voice engine could not be created.", error)
        }
        Log.i(
            TAG,
            "${spec.label} ready in ${(System.nanoTime() - started) / 1_000_000} ms, " +
                "sampleRate=${created.sampleRate()} speakers=${created.numSpeakers()} " +
                "threads=$threads",
        )
        tts = created
        return created
    }

    /**
     * Synthesise one sentence. The reader always speaks a single sentence, so
     * the sentence index stays exactly in step with the audio.
     */
    fun speak(text: String, voice: Voice, speed: Float): Clip {
        val engine = prepare()
        val rate = (speed * voice.paceCorrection(spec)).coerceIn(0.5f, 2.0f)
        val spoken = speakable(text)
        val audio = if (spec.steps > 0) {
            // A flow-matching model takes a step count, and the step count is
            // the speed/quality dial: the cost per clip is very nearly linear
            // in it. Passed here rather than left at the library default so the
            // measured value is the one that ships.
            engine.generateWithConfig(
                spoken,
                GenerationConfig(
                    silenceScale = 1.0f,
                    speed = rate,
                    sid = voice.speakerId(spec),
                    numSteps = spec.steps,
                ),
            )
        } else {
            engine.generate(spoken, voice.speakerId(spec), rate)
        }
        if (audio.samples.isEmpty()) throw Failure("The voice engine returned no audio.")
        // Done here, once per sentence, so a clip is already clean by the time
        // it is cached and cannot be filtered twice.
        val samples = if (spec == ModelSpec.Kokoro) {
            ClipCleanup.apply(audio.samples, audio.sampleRate.toDouble())
        } else {
            // Only the int8 Kokoro vocoder carries the 4800 Hz tone and the DC
            // offset, and filtering a clean signal only costs a pass over it.
            // Measured on one sentence from each shipped model: DC offset
            // relative to peak is +0.06 % for piper de_DE-thorsten-medium,
            // -0.00 % for en_US-lessac-medium and 0.00 % for both low-tier
            // voices, against the 2-3 % that ClipCleanup exists for. There is
            // no fraction-of-sample-rate tone either: the energy at
            // sampleRate/5 differs from voice to voice (+7.9, +7.2, +1.8,
            // -1.7 dB), which by the three-fact test in CLAUDE.md makes it
            // speech, not an artefact of the vocoder.
            audio.samples
        }
        return Clip(samples, audio.sampleRate)
    }

    fun release() {
        tts?.release()
        tts = null
    }

    companion object {
        private const val TAG = "ReaderEngine"

        /**
         * How many threads the engine gets.
         *
         * Measured on the Nokia G22 (two Cortex-A75, six A55), more than four
         * makes synthesis no faster and for Kokoro slightly slower, because the
         * graph ends up waiting on the little cores. Four is the cap for that
         * reason.
         *
         * It used to subtract two for the little cores, which on a phone with
         * *only* four cores — the Mudita Kompakt's four A53s — left two threads
         * on a machine where all four are the same and none is a straggler. The
         * cap stays; the subtraction is gone. On the G22 this is the same
         * number as before.
         *
         * Which count actually wins on a given device is a measurement, not a
         * formula: the e-ink build's self-test runs the ladder at 1, 2 and 4 so
         * the answer can be read off the screen.
         */
        fun threadCount(): Int =
            max(1, min(4, Runtime.getRuntime().availableProcessors()))

        /**
         * What the voice is given, which is not quite what the page shows.
         *
         * A lexicon-driven phonemiser does not know a word wearing quotation
         * marks, so a quoted word was being dropped mid-sentence on iOS.
         * Stripping the marks puts the word back. The word *count* is left
         * untouched, so the word marker still lines up with the text on screen.
         */
        fun speakable(text: String): String {
            var out = text
            for (mark in listOf("“", "”", "„", "«", "»", "\"")) {
                out = out.replace(mark, "")
            }
            // Keep apostrophes: a lexicon needs them for contractions.
            out = out.replace('‘', '\'').replace('’', '\'')
            // Dashes are not in the lexicon either; a comma keeps the pause.
            out = out.replace('—', ',').replace('–', ',')
            out = out.replace('\n', ' ')
            return out.trim()
        }
    }
}
