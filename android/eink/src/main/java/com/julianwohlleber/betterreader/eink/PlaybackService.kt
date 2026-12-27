package com.julianwohlleber.betterreader.eink

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.IBinder
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/**
 * The reading, as the rest of the phone sees it.
 *
 * Two things the owner found on the device, both of which come back to the same
 * omission — the app made sound without telling Android it was playing:
 *
 *  1. The reading did not appear among the media players, so it could not be
 *     paused from the shade or the lock screen. Android builds that panel out
 *     of a notification in `MediaStyle` that names a [MediaSession]. There was
 *     neither, so there was no panel. A session also brings the headset button
 *     and anything else that sends a media key.
 *  2. A foreground service is what keeps the reading alive once the screen goes
 *     off and the app is no longer in front. Without one, an audiobook on a
 *     phone is at the mercy of the next memory sweep.
 *
 * The framework's own `MediaSession` is used rather than a support library.
 * `minSdk` here is 26 and the class has been in Android since 21, so the
 * dependency would buy nothing but 300 kB.
 *
 * The service plays nothing itself. It holds the session and the notification,
 * reads [NowPlaying] for what to show, and calls the four verbs the model put
 * there. When [NowPlaying.state] goes null — the book was closed — it takes
 * that as its notice to leave.
 */
class PlaybackService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var session: MediaSession? = null
    private var started = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        channel()
        session = MediaSession(this, TAG).apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() {
                    NowPlaying.controls?.play?.invoke()
                }

                override fun onPause() {
                    NowPlaying.controls?.pause?.invoke()
                }

                override fun onStop() {
                    NowPlaying.controls?.pause?.invoke()
                }

                override fun onSkipToNext() {
                    NowPlaying.controls?.nextChapter?.invoke()
                }

                override fun onSkipToPrevious() {
                    NowPlaying.controls?.previousChapter?.invoke()
                }
            })
            isActive = true
        }
        scope.launch {
            NowPlaying.state.collect { state ->
                if (state == null) leave() else show(state)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PLAY -> NowPlaying.controls?.play?.invoke()
            ACTION_PAUSE -> NowPlaying.controls?.pause?.invoke()
            ACTION_NEXT -> NowPlaying.controls?.nextChapter?.invoke()
            ACTION_PREVIOUS -> NowPlaying.controls?.previousChapter?.invoke()
        }
        // Android gives a service five seconds to put up its notification, and
        // counts from this call however long the state flow takes to arrive.
        val state = NowPlaying.state.value
        if (state == null) leave() else show(state)
        return START_NOT_STICKY
    }

    /** Post, or re-post, the one notification this service owns. */
    private fun show(state: NowPlaying.State) {
        val session = session ?: return

        session.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, state.heading)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, state.author)
                .putString(MediaMetadata.METADATA_KEY_ALBUM, state.book)
                .build()
        )
        session.setPlaybackState(
            PlaybackState.Builder()
                .setActions(
                    PlaybackState.ACTION_PLAY or
                        PlaybackState.ACTION_PAUSE or
                        PlaybackState.ACTION_PLAY_PAUSE or
                        PlaybackState.ACTION_STOP or
                        PlaybackState.ACTION_SKIP_TO_NEXT or
                        PlaybackState.ACTION_SKIP_TO_PREVIOUS
                )
                .setState(
                    if (state.playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                    // The position is not published. A spoken book has no
                    // meaningful millisecond: the engine makes the audio one
                    // sentence at a time and there is no total duration to
                    // measure a position against. A progress bar drawn from a
                    // made-up number is worse than none.
                    PlaybackState.PLAYBACK_POSITION_UNKNOWN,
                    1.0f,
                )
                .build()
        )

        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(state.heading.ifEmpty { state.book })
            .setContentText(state.book)
            .setSubText(state.author)
            .setContentIntent(
                PendingIntent.getActivity(
                    this,
                    0,
                    Intent(this, ReaderActivity::class.java)
                        .setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    PendingIntent.FLAG_IMMUTABLE,
                )
            )
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(state.playing)
            .addAction(action(R.drawable.ic_media_previous, "Kapitel zurück", ACTION_PREVIOUS))
            .addAction(
                if (state.playing) {
                    action(R.drawable.ic_media_pause, "Anhalten", ACTION_PAUSE)
                } else {
                    action(R.drawable.ic_media_play, "Vorlesen", ACTION_PLAY)
                }
            )
            .addAction(action(R.drawable.ic_media_next, "Kapitel weiter", ACTION_NEXT))
            .setStyle(
                Notification.MediaStyle()
                    .setMediaSession(session.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2)
            )
            .build()

        if (started) {
            getSystemService(NotificationManager::class.java)
                ?.notify(NOTIFICATION, notification)
        } else {
            startInForeground(notification)
            started = true
        }
    }

    private fun startInForeground(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
            )
        } else {
            startForeground(NOTIFICATION, notification)
        }
    }

    private fun action(icon: Int, title: String, what: String): Notification.Action =
        Notification.Action.Builder(
            android.graphics.drawable.Icon.createWithResource(this, icon),
            title,
            PendingIntent.getService(
                this,
                what.hashCode(),
                Intent(this, PlaybackService::class.java).setAction(what),
                PendingIntent.FLAG_IMMUTABLE,
            ),
        ).build()

    private fun leave() {
        Log.i(TAG, "no book open, leaving")
        session?.isActive = false
        stopForeground(STOP_FOREGROUND_REMOVE)
        started = false
        stopSelf()
    }

    private fun channel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL) != null) return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL,
                "Vorlesen",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Steuerung für das laufende Buch."
                setShowBadge(false)
                enableVibration(false)
                setSound(null, null)
            }
        )
    }

    override fun onDestroy() {
        scope.cancel()
        session?.release()
        session = null
        super.onDestroy()
    }

    companion object {
        private const val TAG = "betterReader"
        private const val CHANNEL = "reading"
        private const val NOTIFICATION = 1

        const val ACTION_PLAY = "com.julianwohlleber.betterreader.PLAY"
        const val ACTION_PAUSE = "com.julianwohlleber.betterreader.PAUSE"
        const val ACTION_NEXT = "com.julianwohlleber.betterreader.NEXT"
        const val ACTION_PREVIOUS = "com.julianwohlleber.betterreader.PREVIOUS"
    }
}
