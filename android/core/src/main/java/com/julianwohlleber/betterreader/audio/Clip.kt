package com.julianwohlleber.betterreader.audio

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * One synthesised sentence.
 *
 * `speechStart` and `speechEnd` are where the voice actually begins and ends
 * inside the clip. Kokoro pads every clip with roughly 60 ms of silence at the
 * front and 60–100 ms at the back; spreading the words across the whole clip
 * therefore hands about 8 % of a short sentence to silence, and the marker runs
 * that far ahead of the voice from the first word on.
 */
class Clip(val samples: FloatArray, val sampleRate: Int) {

    val duration: Double =
        if (sampleRate > 0) samples.size.toDouble() / sampleRate else 0.0

    val speechStart: Double
    val speechEnd: Double

    init {
        val window = speechWindow(samples, sampleRate, duration)
        speechStart = window.first
        speechEnd = window.second
    }

    val frames: Int get() = samples.size

    private companion object {
        /** First and last moment carrying sound, found by frame energy. */
        fun speechWindow(
            samples: FloatArray,
            sampleRate: Int,
            total: Double,
        ): Pair<Double, Double> {
            if (sampleRate <= 0 || samples.size <= 512) return 0.0 to total

            val frame = 256
            val count = samples.size / frame
            val energies = DoubleArray(count)
            var peak = 0.0
            for (index in 0 until count) {
                var sum = 0.0
                val base = index * frame
                for (offset in 0 until frame) {
                    val value = samples[base + offset].toDouble()
                    sum += value * value
                }
                val rms = sqrt(sum / frame)
                energies[index] = rms
                peak = max(peak, rms)
            }

            val threshold = max(peak * 0.02, 1e-4)
            val first = energies.indexOfFirst { it > threshold }
            val last = energies.indexOfLast { it > threshold }
            if (first < 0 || last < 0) return 0.0 to total

            val start = (first * frame).toDouble() / sampleRate
            val end = ((last + 1) * frame).toDouble() / sampleRate
            return start to min(end, total)
        }
    }
}
