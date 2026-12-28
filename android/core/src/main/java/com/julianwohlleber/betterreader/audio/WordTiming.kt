package com.julianwohlleber.betterreader.audio

/**
 * Where each word of a sentence falls inside the synthesised clip.
 *
 * A system synthesiser hands you a word callback; a neural model does not.
 * sherpa-onnx returns only samples, so the word marker is derived: the clip's
 * exact duration is known, and it is shared out across the words by how long
 * each one takes to say — syllables, not letters — with an extra share for the
 * pause a comma or a full stop creates.
 *
 * The *sentence* marker stays exact regardless, because one sentence is one
 * clip. The word position is roughly 100–200 ms accurate. An exact one is
 * possible — the model exposes per-token durations — but needs the tokenisation
 * done directly rather than through sherpa.
 */
data class WordTiming(
    /** Character offsets into the sentence text. */
    val start: Int,
    val end: Int,
    val from: Double,
    val until: Double,
)

object WordTimings {

    /**
     * Lay the words across the stretch that actually carries voice.
     *
     * The clip is longer than the speech: Kokoro pads it with silence at both
     * ends. Measuring that padding and starting the first word after it is what
     * stops the marker from running ahead of the voice.
     */
    fun plan(text: String, speechStart: Double, speechEnd: Double): List<WordTiming> {
        val duration = speechEnd - speechStart
        if (duration <= 0) return emptyList()

        data class Span(val start: Int, val end: Int, val weight: Double)
        val spans = ArrayList<Span>()

        var index = 0
        while (index < text.length) {
            // skip anything that is not a word character
            while (index < text.length && !isWordCharacter(text[index])) index++
            if (index >= text.length) break
            val start = index
            while (index < text.length && isWordCharacter(text[index])) index++
            val end = index

            var weight = syllables(text, start, end).toDouble()
            // the pause after punctuation belongs to the word before it
            var look = index
            while (look < text.length && text[look] == ' ') look++
            if (look < text.length) {
                when (text[look]) {
                    '.', '!', '?', ':', ';' -> weight += 1.6
                    ',' -> weight += 0.7
                }
            }
            spans.add(Span(start, end, weight))
        }

        val total = spans.sumOf { it.weight }
        if (total <= 0) return emptyList()

        var cursor = speechStart
        return spans.map { span ->
            val length = duration * (span.weight / total)
            WordTiming(span.start, span.end, cursor, cursor + length).also { cursor += length }
        }
    }

    /**
     * The stretch to lay the marker over: the word being spoken and the one or
     * two that follow it.
     *
     * A band over a single word flickers from one short word to the next and
     * reads as a box blinking, not as a marker. Two words, three when they are
     * short, make a swipe wide enough to look like one stroke being drawn along
     * the line — and the word actually being spoken is always the first one
     * under it, so the marker leads rather than lags.
     */
    fun markerSpan(time: Double, plan: List<WordTiming>): IntRange? {
        val startIndex = indexAt(time, plan) ?: return null
        val from = plan[startIndex].start

        var last = startIndex
        while (last + 1 < plan.size &&
            last - startIndex < 2 &&                 // three words at most
            plan[last].end - from < 14               // already wide enough?
        ) last++

        return from until plan[last].end
    }

    private fun indexAt(time: Double, plan: List<WordTiming>): Int? {
        if (plan.isEmpty()) return null
        var low = 0
        var high = plan.size - 1
        while (low <= high) {
            val mid = (low + high) / 2
            when {
                time < plan[mid].from -> high = mid - 1
                time >= plan[mid].until -> low = mid + 1
                else -> return mid
            }
        }
        return if (time >= plan.last().until) plan.size - 1
        else low.coerceIn(0, plan.size - 1)
    }

    private fun isWordCharacter(c: Char): Boolean =
        c.isLetterOrDigit() || c == '\'' || c == '’' || c == '-'

    /** Vowel groups, which track speaking time far better than letter count. */
    private fun syllables(text: String, start: Int, end: Int): Int {
        var count = 0
        var previousWasVowel = false
        for (i in start until end) {
            val isVowel = text[i].lowercaseChar() in "aeiouy"
            if (isVowel && !previousWasVowel) count++
            previousWasVowel = isVowel
        }
        val length = end - start
        if (length > 2 && text[end - 1].lowercaseChar() == 'e' && count > 1) count--
        return count.coerceAtLeast(1)
    }
}
