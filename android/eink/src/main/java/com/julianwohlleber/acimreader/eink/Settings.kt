package com.julianwohlleber.acimreader.eink

import android.content.Context
import android.content.SharedPreferences

/**
 * What the reader can change, and what each choice costs the panel.
 *
 * Kept apart from the audio settings, which live in [com.julianwohlleber.acimreader.audio.AudioReader]
 * because a clip's cache key depends on them. Nothing here changes a clip.
 */
enum class Marker(val label: String, val note: String) {
    /**
     * The sentence being read, reversed out of a black block.
     *
     * The strongest of the three and the largest dirty rectangle, so the one
     * that builds ghosting fastest. It changes every few seconds rather than
     * every few hundred milliseconds, which is what makes it affordable at all.
     */
    SENTENCE("Satz umgekehrt", "Am deutlichsten. Schreibt die meisten Pixel neu."),

    /**
     * A thick bar in the margin beside the lines the sentence occupies.
     *
     * The quiet one, and the only marker that never touches a text pixel: the
     * letters are not redrawn when it moves, so ghosting stays inside a 6 dp
     * strip at the edge of the page. If the flash turns out to be intrusive on
     * this panel, this is the setting to try.
     */
    MARGIN("Strich am Rand", "Rührt keinen Buchstaben an. Am schonendsten."),

    /**
     * A rule under the two or three words being spoken.
     *
     * Word-level, so it moves several times per sentence. Drawn as an underline
     * rather than a block for the same reason the margin bar exists — the dirty
     * rectangle is one line of pixels high.
     */
    WORD("Wort unterstrichen", "Folgt der Stimme Wort für Wort. Refresht am häufigsten."),

    NONE("Keine Markierung", "Nur Umblättern. Das ruhigste Bild.");

    val followsWords: Boolean get() = this == WORD
}

class Settings(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences("eink.reader", Context.MODE_PRIVATE)

    var fontSize: Float
        get() = prefs.getFloat(KEY_FONT, 21f)
        set(value) = prefs.edit().putFloat(KEY_FONT, value.coerceIn(16f, 30f)).apply()

    var marker: Marker
        get() = runCatching { Marker.valueOf(prefs.getString(KEY_MARKER, null) ?: "") }
            .getOrDefault(Marker.MARGIN)
        set(value) = prefs.edit().putString(KEY_MARKER, value.name).apply()

    /** The 16 kHz voices: measured 30 % faster, audibly duller. */
    var lightVoice: Boolean
        get() = prefs.getBoolean(KEY_LIGHT, false)
        set(value) = prefs.edit().putBoolean(KEY_LIGHT, value).apply()

    /** Full refresh after this many partial ones. 0 turns it off. */
    var flashEvery: Int
        get() = prefs.getInt(KEY_FLASH, Panel.DEFAULT_EVERY)
        set(value) = prefs.edit().putInt(KEY_FLASH, value.coerceIn(0, 60)).apply()

    /** Page turn with the volume rocker. */
    var volumeTurnsPages: Boolean
        get() = prefs.getBoolean(KEY_VOLUME, true)
        set(value) = prefs.edit().putBoolean(KEY_VOLUME, value).apply()

    var lastBookId: String?
        get() = prefs.getString(KEY_BOOK, null)
        set(value) = prefs.edit().putString(KEY_BOOK, value).apply()

    private companion object {
        const val KEY_FONT = "fontSize"
        const val KEY_MARKER = "marker"
        const val KEY_LIGHT = "lightVoice"
        const val KEY_FLASH = "flashEvery"
        const val KEY_VOLUME = "volumePages"
        const val KEY_BOOK = "lastBook"
    }
}
