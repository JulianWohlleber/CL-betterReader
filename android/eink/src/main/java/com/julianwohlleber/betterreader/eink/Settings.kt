package com.julianwohlleber.betterreader.eink

import android.content.Context
import android.content.SharedPreferences

/**
 * What the reader can change, and what each choice costs the panel.
 *
 * Kept apart from the audio settings, which live in [com.julianwohlleber.betterreader.audio.AudioReader]
 * because a clip's cache key depends on them. Nothing here changes a clip.
 */

class Settings(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences("eink.reader", Context.MODE_PRIVATE)

    var fontSize: Float
        get() = prefs.getFloat(KEY_FONT, 21f)
        set(value) = prefs.edit().putFloat(KEY_FONT, value.coerceIn(16f, 30f)).apply()

    /**
     * Reading with nothing but the book on the screen.
     *
     * Remembered, because someone who wants the page bare wants it bare the
     * next time too.
     */
    var minimized: Boolean
        get() = prefs.getBoolean(KEY_MINIMIZED, false)
        set(value) = prefs.edit().putBoolean(KEY_MINIMIZED, value).apply()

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

    /** The library tab last looked at. */
    var articlesTab: Boolean
        get() = prefs.getBoolean(KEY_TAB, false)
        set(value) = prefs.edit().putBoolean(KEY_TAB, value).apply()

    private companion object {
        const val KEY_TAB = "articlesTab"
        const val KEY_FONT = "fontSize"
        const val KEY_MINIMIZED = "minimized"
        const val KEY_LIGHT = "lightVoice"
        const val KEY_FLASH = "flashEvery"
        const val KEY_VOLUME = "volumePages"
        const val KEY_BOOK = "lastBook"
    }
}
