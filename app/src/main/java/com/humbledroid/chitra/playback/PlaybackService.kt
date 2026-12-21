package com.humbledroid.chitra.playback

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.IBinder
import androidx.core.content.ContextCompat
import com.humbledroid.chitra.ChitraApp
import com.humbledroid.chitra.R
import com.humbledroid.chitra.player.PlayerActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Runs only while audio plays with the player screen out of sight. Keeps the process
 * alive and gives the user notification, lock-screen and headset controls.
 */
class PlaybackService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var playback: PlaybackSession
    private lateinit var mediaSession: MediaSession

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        playback = (application as ChitraApp).playback
        val engine = playback.engine
        createChannel()

        mediaSession = MediaSession(this, "Chitra").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() = engine.play()
                override fun onPause() = engine.pause()
                override fun onStop() = close()
                override fun onSeekTo(pos: Long) = engine.seekExact(pos / 1000.0)
                override fun onFastForward() = engine.seekRelative(10.0)
                override fun onRewind() = engine.seekRelative(-10.0)
            })
            setSessionActivity(openPlayerIntent())
            isActive = true
        }

        scope.launch {
            combine(engine.state, playback.nowPlaying) { s, now ->
                Triple(s.isPaused, s.durationSec, now?.title ?: s.title)
            }.distinctUntilChanged().collect { (paused, duration, title) ->
                mediaSession.setMetadata(
                    MediaMetadata.Builder()
                        .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                        .putLong(MediaMetadata.METADATA_KEY_DURATION, (duration * 1000).toLong())
                        .build(),
                )
                mediaSession.setPlaybackState(
                    PlaybackState.Builder()
                        .setActions(
                            PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
                                PlaybackState.ACTION_STOP or PlaybackState.ACTION_SEEK_TO or
                                PlaybackState.ACTION_FAST_FORWARD or PlaybackState.ACTION_REWIND,
                        )
                        .setState(
                            if (paused) PlaybackState.STATE_PAUSED else PlaybackState.STATE_PLAYING,
                            (engine.positionSec() * 1000).toLong(),
                            if (paused) 0f else engine.state.value.speed.toFloat(),
                        )
                        .build(),
                )
                getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification(title, paused))
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val engine = playback.engine
        when (intent?.action) {
            ACTION_TOGGLE -> engine.togglePause()
            ACTION_CLOSE -> { close(); return START_NOT_STICKY }
        }
        val s = engine.state.value
        val notification = buildNotification(playback.nowPlaying.value?.title ?: s.title, s.isPaused)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        return START_NOT_STICKY
    }

    /** The notification's ✕: stop playing and go away. */
    private fun close() {
        playback.engine.pause()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        running = false
        scope.cancel()
        mediaSession.release()
        super.onDestroy()
    }

    private fun buildNotification(title: String, paused: Boolean): Notification {
        val toggle = Notification.Action.Builder(
            Icon.createWithResource(this, if (paused) R.drawable.ic_notif_play else R.drawable.ic_notif_pause),
            if (paused) "Play" else "Pause",
            serviceIntent(ACTION_TOGGLE),
        ).build()
        val closeAction = Notification.Action.Builder(
            Icon.createWithResource(this, R.drawable.ic_notif_close), "Close", serviceIntent(ACTION_CLOSE),
        ).build()
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_chitra)
            .setContentTitle(title)
            .setContentText("Chitra")
            .setContentIntent(openPlayerIntent())
            .setOngoing(!paused)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(toggle)
            .addAction(closeAction)
            .setStyle(Notification.MediaStyle().setMediaSession(mediaSession.sessionToken).setShowActionsInCompactView(0, 1))
            .build()
    }

    private fun serviceIntent(action: String) = PendingIntent.getService(
        this, action.hashCode(), Intent(this, PlaybackService::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun openPlayerIntent() = PendingIntent.getActivity(
        this, 0, Intent(this, PlayerActivity::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun createChannel() {
        val channel = NotificationChannel(CHANNEL_ID, "Playback", NotificationManager.IMPORTANCE_LOW).apply {
            description = "Controls while a video plays in the background"
            setShowBadge(false)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    companion object {
        private const val CHANNEL_ID = "playback"
        private const val NOTIFICATION_ID = 1
        private const val ACTION_TOGGLE = "toggle"
        private const val ACTION_CLOSE = "close"

        @Volatile var running = false
            private set

        fun start(context: Context) =
            ContextCompat.startForegroundService(context, Intent(context, PlaybackService::class.java))

        fun stop(context: Context) = context.stopService(Intent(context, PlaybackService::class.java))
    }
}
