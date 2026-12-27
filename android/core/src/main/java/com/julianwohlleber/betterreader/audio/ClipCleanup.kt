package com.julianwohlleber.betterreader.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/**
 * Takes two defects out of every clip the voice model produces.
 *
 * Measured on the iOS build of this same model, on all three voices and at
 * every speed the app offers: a steady tone at exactly 4800 Hz with its second
 * harmonic at 9600 Hz, standing up to 33 dB above everything around it, and a
 * DC offset of two to three percent. The tone is what you hear as a whine
 * behind the voice. It is there in the pauses between words too, which is what
 * gives it away as something other than speech.
 *
 * Both come from quantising the vocoder to int8, so they are a property of the
 * file, not of the platform: the same filter is needed here. Two things prove
 * it is the model and not the playback path — the frequencies are an exact
 * fraction of the sample rate (4800 = 24000 / 5), and they move with neither
 * the speaker nor the speed. Nothing in a human voice behaves like that.
 *
 * Because the tones are narrow and their frequencies exact, a pair of deep
 * notches removes them without touching the voice: measured across 200–4000 Hz,
 * the band that carries speech, the filter changes the signal by 0.007 dB,
 * while the tone at 4800 Hz drops from +31 dB to −11 dB relative to its
 * surroundings.
 */
object ClipCleanup {

    /** Cutting DC also removes a click the offset caused at every clip edge. */
    private const val DC_CUTOFF = 30.0

    /**
     * Narrow enough to leave the sibilants around it alone: at this Q the notch
     * is some 80 Hz wide.
     */
    private const val NOTCH_Q = 60.0

    /** Filters in place and returns the same array, which the caller owns. */
    fun apply(samples: FloatArray, sampleRate: Double): FloatArray {
        if (sampleRate <= 0 || samples.size <= 4) return samples

        // Derived, not hard-coded: the artefact sits at a fixed fraction of
        // whatever rate the model runs at, so it follows the model.
        val fundamental = sampleRate / 5
        val harmonic = fundamental * 2
        if (harmonic >= sampleRate / 2) return samples

        val dc = DcBlocker(DC_CUTOFF, sampleRate)
        val low = Biquad.notch(fundamental, sampleRate, NOTCH_Q)
        val high = Biquad.notch(harmonic, sampleRate, NOTCH_Q)

        for (index in samples.indices) {
            var value = samples[index].toDouble()
            value = dc.step(value)
            value = low.step(value)
            value = high.step(value)
            samples[index] = value.toFloat()
        }
        return samples
    }
}

/** One-pole DC blocker. */
private class DcBlocker(cutoff: Double, sampleRate: Double) {
    private val pole = exp(-2 * PI * cutoff / sampleRate)
    private var lastInput = 0.0
    private var lastOutput = 0.0

    fun step(input: Double): Double {
        val output = input - lastInput + pole * lastOutput
        lastInput = input
        lastOutput = output
        return output
    }
}

/** A notch, from the usual bilinear-transform design. */
private class Biquad(
    private val b0: Double,
    private val b1: Double,
    private val b2: Double,
    private val a1: Double,
    private val a2: Double,
) {
    private var x1 = 0.0
    private var x2 = 0.0
    private var y1 = 0.0
    private var y2 = 0.0

    fun step(input: Double): Double {
        val output = b0 * input + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
        x2 = x1
        x1 = input
        y2 = y1
        y1 = output
        return output
    }

    companion object {
        fun notch(frequency: Double, sampleRate: Double, q: Double): Biquad {
            val omega = 2 * PI * frequency / sampleRate
            val alpha = sin(omega) / (2 * q)
            val cosine = cos(omega)
            val a0 = 1 + alpha
            return Biquad(
                b0 = 1 / a0,
                b1 = -2 * cosine / a0,
                b2 = 1 / a0,
                a1 = -2 * cosine / a0,
                a2 = (1 - alpha) / a0,
            )
        }
    }
}
