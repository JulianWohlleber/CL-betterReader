package com.julianwohlleber.betterreader

import android.app.Activity
import android.os.Bundle
import android.util.Log
import android.widget.ScrollView
import android.widget.TextView
import com.julianwohlleber.betterreader.audio.ModelSpec
import com.julianwohlleber.betterreader.audio.SpeechEngine
import com.julianwohlleber.betterreader.audio.Voice
import com.julianwohlleber.betterreader.data.VoiceAssets
import java.io.File
import kotlin.concurrent.thread
import kotlin.math.abs

/**
 * What this phone can actually synthesise.
 *
 * The question that decides the whole design is whether a sentence takes longer
 * to synthesise than to speak. If it does, no amount of look-ahead catches up
 * and streaming is not an option. A Unisoc T606 is two Cortex-A75 cores and six
 * A55s at 1.6 GHz with no accelerator, so this is measured rather than assumed.
 *
 * Started by hand, because it ties up the engine for a minute or two:
 *
 *     adb shell am start -n com.julianwohlleber.betterreader/.BenchmarkActivity \
 *       --es kind piper --ei threads 4
 *     adb logcat -s ReaderBench:I
 *
 * `--es root <path>` points it at a model pushed with `adb push` instead of the
 * one in the APK, so a candidate can be measured without a rebuild. `--ez
 * speakers true` additionally reports the fundamental frequency of a ladder of
 * speaker ids, which is how the three voices were chosen without guessing from
 * their names.
 */
class BenchmarkActivity : Activity() {

    private lateinit var output: TextView

    /**
     * A ladder of real sentences from the book, at the word counts that matter:
     * the 10th percentile, the median (15 words) and the 90th (25).
     */
    private val ladder = listOf(
        "To him I say:",
        "Yet you know not how to do it.",
        "And if it is so for Him, it is so for you.",
        "As we are held as one in God, so do we learn as one in Him.",
        "And as you give your trust to what is good in him, you give it to the good in you.",
        "Only the past is held in memory as you make use of it, " +
            "and so it is a way to hold the past against the now.",
    )

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        output = TextView(this).apply {
            setPadding(48, 96, 48, 48)
            textSize = 11f
            setTextColor(0xFF1A1A1A.toInt())
        }
        setContentView(ScrollView(this).apply {
            setBackgroundColor(0xFFF4F3F0.toInt())
            addView(output)
        })

        // Touching it creates it. `adb push` cannot make this directory itself
        // — only the app may — and a candidate model is pushed into it so it
        // can be measured without rebuilding a 200 MB APK around it.
        Log.i(TAG, "push candidate models to ${getExternalFilesDir(null)}/bench")

        val spec = ModelSpec.named(intent.getStringExtra("kind"))
        val root = intent.getStringExtra("root")
        val threads = intent.getIntExtra("threads", -1)
        val speakers = intent.getBooleanExtra("speakers", false)
        val debug = intent.getBooleanExtra("debug", false)
        thread(name = "reader-bench") { run(spec, root, threads, speakers, debug) }
    }

    private fun say(line: String) {
        Log.i(TAG, line)
        runOnUiThread { output.append(line + "\n") }
    }

    private fun run(
        spec: ModelSpec,
        rootOverride: String?,
        threads: Int,
        speakers: Boolean,
        debug: Boolean,
    ) {
        try {
            say("device: ${android.os.Build.MODEL}  cores=${Runtime.getRuntime().availableProcessors()}")
            say("model: ${spec.label}")

            val root = if (rootOverride != null) {
                File(rootOverride).also { dir ->
                    say("root: $dir (pushed)")
                    say("  readable=${dir.canRead()} isDir=${dir.isDirectory}")
                    for (name in spec.files) {
                        val f = File(dir, name)
                        say("  %-20s exists=%-5s readable=%-5s %d bytes"
                            .format(name, f.exists(), f.canRead(), f.length()))
                    }
                }
            } else {
                val started = System.nanoTime()
                VoiceAssets.prepare(this, spec).also {
                    say("assets ready in ${(System.nanoTime() - started) / 1_000_000} ms")
                }
            }

            val ladders = if (threads > 0) listOf(threads) else listOf(2, 4)
            for (count in ladders) {
                val engine = SpeechEngine(spec, root, threads = count, debug = debug)
                val loadStart = System.nanoTime()
                engine.prepare()
                say("")
                say("=== threads=$count  (engine loaded in ${(System.nanoTime() - loadStart) / 1_000_000} ms) ===")

                // The first call pays for lazily-allocated buffers; it is
                // reported but kept out of the totals.
                val warm = engine.speak(ladder[2], Voice.CLARA, 1.0f)
                say("  warm-up: audio %.2fs (rate %d Hz)".format(warm.duration, warm.sampleRate))

                var audioTotal = 0.0
                var wallTotal = 0.0
                var worst = 0.0
                for (text in ladder) {
                    val words = text.split(Regex("\\s+")).size
                    val started = System.nanoTime()
                    val clip = engine.speak(text, Voice.CLARA, 1.0f)
                    val wall = (System.nanoTime() - started) / 1e9
                    audioTotal += clip.duration
                    wallTotal += wall
                    worst = maxOf(worst, wall / clip.duration)
                    say(
                        "  %2d words  audio %5.2fs  synth %5.2fs  RTF %4.2f  speech %.2f-%.2fs"
                            .format(words, clip.duration, wall, wall / clip.duration,
                                clip.speechStart, clip.speechEnd)
                    )
                }
                say(
                    "  TOTAL     audio %5.2fs  synth %5.2fs  RTF %4.2f  (worst %.2f)"
                        .format(audioTotal, wallTotal, wallTotal / audioTotal, worst)
                )
                if (speakers && spec.voiceCount > 1) reportSpeakers(engine)
                engine.release()
            }
            say("")
            say("RTF below 1.0 means synthesis outruns speech and streaming works.")
            say("done.")
        } catch (error: Throwable) {
            Log.e(TAG, "benchmark failed", error)
            say("FAILED: ${error::class.java.simpleName}: ${error.message}")
        }
    }

    /**
     * Pitch, not names.
     *
     * A multi-speaker model offers hundreds of ids and no useful labels. The
     * reader needs one woman and two men, so each candidate reads the same line
     * and its median fundamental frequency is measured: below about 160 Hz is a
     * man's range, above about 180 Hz a woman's.
     */
    private fun reportSpeakers(engine: SpeechEngine) {
        say("")
        say("  --- speaker pitch (median F0 over the voiced part) ---")
        for (sid in SPEAKER_CANDIDATES) {
            val clip = runCatching {
                engine.prepare().generate(
                    SpeechEngine.speakable(Voice.SAMPLE), sid, 1.0f,
                )
            }.getOrNull() ?: continue
            val f0 = medianF0(clip.samples, clip.sampleRate)
            say("  sid %3d  F0 %5.1f Hz  %s".format(sid, f0, if (f0 < 165) "man" else "woman"))
        }
    }

    /**
     * Median pitch by autocorrelation over 40 ms windows.
     *
     * Only windows with real energy are counted, so the silence Kokoro pads
     * every clip with cannot drag the estimate down.
     */
    private fun medianF0(samples: FloatArray, sampleRate: Int): Double {
        val window = (sampleRate * 0.04).toInt()
        val lowLag = sampleRate / 320      // 320 Hz ceiling
        val highLag = sampleRate / 70      // 70 Hz floor
        if (samples.size < window + highLag) return 0.0

        var peak = 0.0
        for (value in samples) peak = maxOf(peak, abs(value).toDouble())
        val gate = peak * 0.15

        val found = ArrayList<Double>()
        var start = 0
        while (start + window + highLag < samples.size) {
            var energy = 0.0
            for (i in start until start + window) energy += abs(samples[i]).toDouble()
            if (energy / window > gate * 0.3) {
                var bestLag = 0
                var best = 0.0
                for (lag in lowLag..highLag) {
                    var sum = 0.0
                    for (i in start until start + window) {
                        sum += samples[i].toDouble() * samples[i + lag]
                    }
                    if (sum > best) { best = sum; bestLag = lag }
                }
                if (bestLag > 0) found.add(sampleRate.toDouble() / bestLag)
            }
            start += window
        }
        if (found.isEmpty()) return 0.0
        found.sort()
        return found[found.size / 2]
    }

    private companion object {
        const val TAG = "ReaderBench"

        /** Spread across the model's range rather than clustered at the start. */
        val SPEAKER_CANDIDATES = (0..9).toList()
    }
}
