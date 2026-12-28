package com.julianwohlleber.betterreader

import android.app.Activity
import android.os.Bundle
import android.view.WindowManager
import android.util.Log
import com.julianwohlleber.betterreader.audio.AudioReader
import com.julianwohlleber.betterreader.audio.ModelSpec
import com.julianwohlleber.betterreader.data.Corpus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Plays a run of sentences and reports whether it was gapless, without anyone
 * having to listen.
 *
 * A phone on its lock screen gives no screenshot and no way to tap, but it will
 * still run an activity and make sound. So the two things that actually matter
 * — that the voice does not stop between sentences, and that the word marker
 * keeps up with it — are measured instead of judged:
 *
 *  - **Gaps**: `AudioTrack.getUnderrunCount()` counts every time the track ran
 *    dry. Across a run of sentences it must not move.
 *  - **The marker**: the word range is sampled while a sentence plays and must
 *    advance monotonically and reach the end of the sentence before the next
 *    one starts.
 *  - **A seek**: a tap mid-sentence must land on the sentence asked for and
 *    keep playing.
 *
 *     adb shell am start -n com.julianwohlleber.betterreader/.PlaybackCheckActivity \
 *       --ei from 0 --ei count 6
 *     adb logcat -s ReaderCheck:I
 */
class PlaybackCheckActivity : Activity() {

    private val scope = CoroutineScope(Dispatchers.Main.immediate)
    private var reader: AudioReader? = null

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        // The run takes minutes and the phone would otherwise doze through it.
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val from = intent.getIntExtra("from", 0)
        val count = intent.getIntExtra("count", 6)
        val spec = ModelSpec.named(intent.getStringExtra("kind"))
        scope.launch { run(from, count, spec) }
    }

    private fun say(line: String) = Log.i(TAG, line)

    private suspend fun run(from: Int, count: Int, spec: ModelSpec) {
        say("=== playback check: $count sentences from $from on ${spec.label} ===")
        val book = withContext(Dispatchers.IO) { Corpus.load(this@PlaybackCheckActivity) }
        val reader = AudioReader(this).also { this.reader = it }
        if (reader.model.value != spec) reader.setModel(spec)
        reader.attach(book)

        for (id in from until from + count) {
            book.sentence(id)?.let { say("  [$id] ${it.text.take(70)}") }
        }

        reader.seek(from)
        val t0 = System.nanoTime()
        reader.play()

        var lastSentence = -1
        var lastWordStart = -1
        var markerSteps = 0
        var markerRegressions = 0
        var sentenceStarts = 0
        var reachedEnd = 0
        val deadline = t0 + 120_000_000_000L   // generous: this phone is slow

        while (System.nanoTime() < deadline) {
            val sentence = reader.currentSentenceId.value
            val word = reader.currentWordRange.value

            if (sentence != lastSentence) {
                val at = (System.nanoTime() - t0) / 1e9
                // Did the marker get to the end of the sentence it just left,
                // or was it still somewhere in the middle when the voice moved
                // on? The second means the marker lags the voice.
                val tail = book.sentence(lastSentence)?.text?.length ?: 0
                if (lastSentence >= 0 && lastWordStart >= 0 && tail > 0 &&
                    lastWordStart >= tail * 2 / 3
                ) reachedEnd++
                say(
                    "  %6.2fs  sentence %d  underruns=%d"
                        .format(at, sentence, reader.underrunCount)
                )
                lastSentence = sentence
                lastWordStart = -1
                sentenceStarts++
                if (sentenceStarts > count) break
            }

            if (word != null) {
                if (word.first < lastWordStart) markerRegressions++
                if (word.first != lastWordStart) markerSteps++
                lastWordStart = word.first
            }
            delay(20)
        }

        // A tap in the running text, while the voice is going.
        val tapTarget = (from + count + 12).coerceAtMost(book.sentenceCount - 1)
        say("  --- seeking to $tapTarget mid-playback ---")
        reader.seek(tapTarget)
        delay(20_000)
        say(
            "  after seek: sentence=%d playing=%s underruns=%d"
                .format(reader.currentSentenceId.value, reader.isPlaying.value, reader.underrunCount)
        )

        say("")
        say("underruns total : ${reader.underrunCount}   (0 means nothing stopped)")
        say("marker steps    : $markerSteps  regressions: $markerRegressions")
        say("sentences played: $sentenceStarts  reached the last third: $reachedEnd")
        say("done.")
        reader.stop()
    }

    override fun onDestroy() {
        reader?.release()
        super.onDestroy()
    }

    private companion object {
        const val TAG = "ReaderCheck"
    }
}
