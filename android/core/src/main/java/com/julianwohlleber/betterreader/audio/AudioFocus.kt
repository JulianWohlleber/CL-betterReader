package com.julianwohlleber.betterreader.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager

/**
 * The right to make sound, asked for before speaking and handed back after.
 *
 * Without this the reading is deaf to the rest of the phone: a call comes in
 * and the voice keeps reading underneath it, a navigation instruction arrives
 * and the two talk over each other. Audio focus is Android's way of settling
 * who may be heard, and a media app that does not ask for it is simply a badly
 * behaved one.
 *
 * **Why this pauses rather than ducks.** The polite default for music is to
 * drop the volume while something short plays over it. For spoken word that is
 * useless — speech at a third of its volume under other speech is not quieter,
 * it is unintelligible, and the listener has lost the sentence either way. So
 * [setWillPauseWhenDucked] is on: the system hands this app the transient loss
 * instead of quietly turning it down, and the reading stops where it is and
 * picks up at the same sentence afterwards. The same reasoning is why the
 * track is built with [AudioAttributes.CONTENT_TYPE_SPEECH].
 *
 * Nothing here decides *whether* to resume; that belongs to the reader, which
 * knows whether the listener has pressed pause in the meantime.
 *
 * @param onLoss called when the reading must stop. `permanent` is false for
 *   the short interruptions — a call, a spoken direction — after which [onGain]
 *   will follow; true when another app has taken over for good, and nothing
 *   further is coming.
 * @param onGain called when a short interruption is over.
 */
internal class AudioFocus(
    context: Context,
    private val onLoss: (permanent: Boolean) -> Unit,
    private val onGain: () -> Unit,
) {

    private val manager: AudioManager? =
        context.applicationContext.getSystemService(AudioManager::class.java)

    /** Whether this app currently holds focus, as far as it has been told. */
    private var held = false

    private val request: AudioFocusRequest =
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener { change ->
                when (change) {
                    AudioManager.AUDIOFOCUS_LOSS -> {
                        // Taken for good. The system has already dropped it on
                        // this side, so there is nothing to hand back.
                        held = false
                        onLoss(true)
                    }
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK ->
                        onLoss(false)
                    AudioManager.AUDIOFOCUS_GAIN -> onGain()
                }
            }
            .build()

    /**
     * Ask to be heard. True if the reading may sound.
     *
     * A phone with no audio service at all is not a reason to refuse to read,
     * so that case answers yes.
     */
    fun take(): Boolean {
        val manager = manager ?: return true
        if (held) return true
        held = manager.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        return held
    }

    /** Give it back. Idempotent: calling it twice is not an error. */
    fun give() {
        val manager = manager ?: return
        if (!held) return
        manager.abandonAudioFocusRequest(request)
        held = false
    }
}
