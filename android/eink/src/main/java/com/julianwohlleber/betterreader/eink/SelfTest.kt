package com.julianwohlleber.betterreader.eink

import android.content.Context
import android.os.Build
import android.util.Log
import com.julianwohlleber.betterreader.audio.ModelSpec
import com.julianwohlleber.betterreader.audio.SpeechEngine
import com.julianwohlleber.betterreader.audio.Voice
import com.julianwohlleber.betterreader.data.BookSpec
import com.julianwohlleber.betterreader.data.Shelf
import com.julianwohlleber.betterreader.data.VoiceAssets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * What *this* phone can actually do, shown on its own screen.
 *
 * No phone was attached to the machine this was built on, and the owner
 * sideloads the APK himself — so `adb logcat` is not available for the target
 * and the usual loop of build, install, measure does not close. On this device
 * the screen is the only channel there is.
 *
 * It measures the same things `BenchmarkActivity` and `PlaybackCheckActivity`
 * measure over `adb`, on the same ladder of sentences, so a number read off
 * this screen is comparable with every number in `android/BENCHMARK.md`:
 *
 *  - **RTF per sentence length.** A sentence that takes longer to synthesise
 *    than to speak cannot be streamed, and no depth of look-ahead fixes it:
 *    above 1.0 the engine falls further behind for every second spoken, without
 *    bound. This is the number the whole engine choice turns on.
 *  - **Thread count.** Four is capped in [SpeechEngine.threadCount] because
 *    more did not help on a phone with six little cores. On four identical A53s
 *    that reasoning may not hold, so the ladder is run at 1, 2 and 4 and the
 *    answer read off rather than assumed.
 *  - **`AudioTrack.getUnderrunCount()`**, which is the hardware's own statement
 *    about whether a reading was gapless. Zero across a run means nothing
 *    stopped. It is not settled by listening.
 *
 * Also the facts about the device that were unknown when this was written: the
 * Android version, the ABI list, and how many cores there are.
 */
object SelfTest {

    /**
     * A ladder of real sentences at the word counts that matter — the 10th
     * percentile, the median (15 words) and the 90th (25). The same ladder
     * `BenchmarkActivity` uses, so the numbers can be put side by side.
     */
    val LADDER_EN = listOf(
        "To him I say:",
        "Yet you know not how to do it.",
        "And if it is so for Him, it is so for you.",
        "As we are held as one in God, so do we learn as one in Him.",
        "And as you give your trust to what is good in him, you give it to the good in you.",
        "Only the past is held in memory as you make use of it, " +
            "and so it is a way to hold the past against the now.",
    )

    /** The same ladder in German, from *Faust I* — the book that needs it. */
    val LADDER_DE = listOf(
        "Habe nun, ach!",
        "Da steh ich nun, ich armer Thor!",
        "Und sehe, daß wir nichts wissen können!",
        "Das will mir schier das Herz verbrennen. " +
            "Zwar bin ich gescheidter als alle die Laffen,",
        "Mir ist nicht bange, daß ich irre, doch ich fürchte nur, " +
            "daß ich mich selbst verliere ganz und gar.",
        "O sähst du, voller Mondenschein, zum letztenmal auf meine Pein, " +
            "den ich so manche Mitternacht an diesem Pult herangewacht.",
    )

    data class Row(val words: Int, val audio: Double, val synthesis: Double) {
        val rtf: Double get() = if (audio > 0) synthesis / audio else Double.NaN
    }

    data class Result(
        val label: String,
        val threads: Int,
        val loadMs: Long,
        val extractMs: Long,
        val sampleRate: Int,
        val rows: List<Row>,
    ) {
        val audio: Double get() = rows.sumOf { it.audio }
        val synthesis: Double get() = rows.sumOf { it.synthesis }
        val rtf: Double get() = if (audio > 0) synthesis / audio else Double.NaN
        val worst: Double get() = rows.maxOfOrNull { it.rtf } ?: Double.NaN

        /**
         * The verdict, stated as the measurement allows it to be stated.
         *
         * The threshold is the worst *sentence*, not the mean: the look-ahead
         * is three sentences deep, so one slow sentence is carried, but a worst
         * case above 1.0 means the engine can fall behind and the margin is
         * being spent rather than held.
         */
        val verdict: String
            get() = when {
                rtf.isNaN() -> "Keine Messung"
                rtf >= 1.0 -> "Zu langsam — die Stimme bleibt stehen"
                worst >= 1.0 -> "Knapp — ein einzelner Satz überschreitet Echtzeit"
                rtf >= 0.8 -> "Knapp, aber es läuft"
                else -> "Reicht"
            }
    }

    /** The facts about this device that were guesses when the app was written. */
    fun device(): List<Pair<String, String>> = listOf(
        "Gerät" to "${Build.MANUFACTURER} ${Build.MODEL}",
        "Android" to "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
        "ABIs" to Build.SUPPORTED_ABIS.joinToString(", "),
        "Kerne" to Runtime.getRuntime().availableProcessors().toString(),
        "Threads" to SpeechEngine.threadCount().toString(),
    )

    /**
     * Run the ladder once, with its own engine.
     *
     * A separate engine from the reader's, because the thread count is the
     * thing being measured and the reader's is already built. It is released
     * before returning: two 63 MB models loaded at once on a phone of this size
     * is not worth finding out about by accident.
     */
    suspend fun run(
        context: Context,
        spec: ModelSpec,
        book: BookSpec,
        threads: Int,
        onProgress: (String) -> Unit = {},
    ): Result = withContext(Dispatchers.Default) {
        onProgress("Stimme wird ausgepackt …")
        val extractStart = System.nanoTime()
        val root: File = withContext(Dispatchers.IO) { VoiceAssets.prepare(context, spec) }
        val extractMs = (System.nanoTime() - extractStart) / 1_000_000

        onProgress("Stimme wird geladen …")
        val loadStart = System.nanoTime()
        val engine = SpeechEngine(spec, root, threads = threads)
        val tts = engine.prepare()
        val loadMs = (System.nanoTime() - loadStart) / 1_000_000

        try {
            // One throwaway sentence first. The first call allocates the
            // arena and warms the graph, and charging that to the shortest
            // sentence is what would make the worst case look worse than it is.
            onProgress("Aufwärmen …")
            runCatching { engine.speak("Hallo.", Voice.CLARA, 1.0f) }

            val ladder = if (book.language.startsWith("de")) LADDER_DE else LADDER_EN
            val rows = ladder.mapIndexed { index, text ->
                onProgress("Satz ${index + 1} von ${ladder.size} …")
                val started = System.nanoTime()
                val clip = engine.speak(text, Voice.CLARA, 1.0f)
                val elapsed = (System.nanoTime() - started) / 1e9
                Row(
                    words = text.split(Regex("\\s+")).size,
                    audio = clip.duration,
                    synthesis = elapsed,
                )
            }
            val result = Result(
                label = spec.label,
                threads = threads,
                loadMs = loadMs,
                extractMs = extractMs,
                sampleRate = tts.sampleRate(),
                rows = rows,
            )
            Log.i(
                TAG,
                "${spec.label} threads=$threads rtf=${"%.3f".format(result.rtf)} " +
                    "worst=${"%.3f".format(result.worst)} load=${loadMs}ms",
            )
            result
        } finally {
            engine.release()
        }
    }

    /** The voice the self-test measures: the one the chosen book would use. */
    fun voiceFor(book: BookSpec, light: Boolean): ModelSpec =
        ModelSpec.Piper.forLanguage(book.language, light)

    val books: List<BookSpec> get() = Shelf.books

    private const val TAG = "PaperSelfTest"
}
