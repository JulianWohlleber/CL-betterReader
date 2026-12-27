package com.julianwohlleber.betterreader.audio

/**
 * The three voices the reader offers, the same three the iOS build offers.
 *
 * Both engines are multi-speaker, so a voice is a speaker id out of one model
 * rather than a model of its own. The Kokoro ids come from that model's own
 * `speaker2id` metadata. Supertonic's ten styles carry no labels at all, so the
 * ids below were chosen by **measuring** each one: the same line was synthesised
 * in all ten and the median fundamental frequency of the voiced part taken.
 *
 *     sid 0  188 Hz    sid 1  235 Hz    sid 2  172 Hz    sid 3  200 Hz
 *     sid 4  149 Hz    sid 5  122 Hz    sid 6   95 Hz    sid 7   99 Hz
 *     sid 8  121 Hz    sid 9  108 Hz
 *
 * So 0 is a woman in a middle register, 6 the deepest of the men, and 4 the
 * highest — which is as close to "young" as pitch alone can get you.
 * `BenchmarkActivity --ez speakers true` reprints the table.
 */
enum class Voice(
    val title: String,
    val describedAs: String,
    private val kokoroId: Int,
    private val kokoroName: String,
    private val supertonicId: Int,
    /**
     * Each Kokoro voice reads at its own natural pace; nudge them towards one
     * another so switching voice does not also change the speed of the book.
     * Supertonic's styles were not measured this way and use 1.0.
     */
    private val kokoroPace: Float,
) {
    CLARA("Clara", "A woman, soft and even", 3, "af_heart", 0, 1.00f),            // 198 wpm
    ARTHUR("Arthur", "An older man, strong but gentle", 16, "am_michael", 6, 1.05f), // 185 wpm
    ELLIS("Ellis", "A young man, curious and quiet", 14, "am_fenrir", 4, 0.95f);  // 204 wpm

    fun speakerId(spec: ModelSpec): Int = when (spec) {
        ModelSpec.Kokoro -> kokoroId
        ModelSpec.Supertonic -> supertonicId
        // One piper model is one speaker, so the voice *is* the model and
        // there is no id to choose. The e-ink reader picks a model by the
        // language of the book instead; see ModelSpec.Piper.
        else -> 0
    }

    /** The model's own name for the voice, shown as the technical subtitle. */
    fun modelName(spec: ModelSpec): String = when (spec) {
        ModelSpec.Kokoro -> kokoroName
        ModelSpec.Supertonic -> "style $supertonicId"
        else -> spec.label
    }

    fun paceCorrection(spec: ModelSpec): Float = when (spec) {
        ModelSpec.Kokoro -> kokoroPace
        else -> 1.0f
    }

    companion object {
        /** A short line each voice can read so you can hear it before choosing. */
        const val SAMPLE = "Every good book is a conversation. Please take notes."

        fun from(name: String?): Voice = entries.firstOrNull { it.name == name } ?: CLARA
    }
}
