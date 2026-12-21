package com.humbledroid.chitra.playback

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import androidx.core.content.ContextCompat
import com.humbledroid.chitra.player.PlayerEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

enum class OrientationMode(val label: String) {
    Auto("Auto rotate to video"),
    Landscape("Landscape"),
    Portrait("Portrait"),
    Sensor("Rotate with phone");

    fun next(): OrientationMode = entries[(ordinal + 1) % entries.size]
}

data class NowPlaying(
    val uri: Uri,
    val title: String,
    val videoId: Long? = null,
    val folderId: Long? = null,
)

/**
 * App-wide playback state: the one engine, what it's playing, and the side effects
 * every player owes the rest of the phone (audio focus, pause on headphone unplug).
 * Lives as long as the process, so playback can outlive the player screen.
 */
class PlaybackSession(private val context: Context, val engine: PlayerEngine, scope: CoroutineScope) {

    private val _nowPlaying = MutableStateFlow<NowPlaying?>(null)
    val nowPlaying: StateFlow<NowPlaying?> = _nowPlaying.asStateFlow()
    fun setNowPlaying(item: NowPlaying?) { _nowPlaying.value = item }

    private val prefs = context.getSharedPreferences("player", Context.MODE_PRIVATE)
    private val _backgroundPlay = MutableStateFlow(prefs.getBoolean("background", false))
    /** Keep playing audio when the user leaves the app (home, lock screen). */
    val backgroundPlay: StateFlow<Boolean> = _backgroundPlay.asStateFlow()
    fun setBackgroundPlay(enabled: Boolean) {
        prefs.edit().putBoolean("background", enabled).apply()
        _backgroundPlay.value = enabled
    }

    private val _orientation = MutableStateFlow(
        runCatching { OrientationMode.valueOf(prefs.getString("orientation", null)!!) }.getOrDefault(OrientationMode.Auto),
    )
    val orientation: StateFlow<OrientationMode> = _orientation.asStateFlow()
    fun setOrientation(mode: OrientationMode) {
        prefs.edit().putString("orientation", mode.name).apply()
        _orientation.value = mode
    }

    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var resumeAfterTransientLoss = false

    private val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                .build(),
        )
        .setOnAudioFocusChangeListener { change ->
            when (change) {
                AudioManager.AUDIOFOCUS_LOSS -> engine.pause()
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                    // A call or navigation prompt: pause, and resume when it's over.
                    resumeAfterTransientLoss = !engine.state.value.isPaused
                    engine.pause()
                }
                AudioManager.AUDIOFOCUS_GAIN -> if (resumeAfterTransientLoss) {
                    resumeAfterTransientLoss = false
                    engine.play()
                }
            }
        }
        .build()

    /** Headphones unplugged / Bluetooth disconnected: pause before audio hits the speaker. */
    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = engine.pause()
    }
    private var noisyRegistered = false

    init {
        scope.launch {
            engine.state.map { !it.isPaused && it.isLoaded }.distinctUntilChanged().collect { playing ->
                if (playing) {
                    audio.requestAudioFocus(focusRequest)
                    if (!noisyRegistered) {
                        ContextCompat.registerReceiver(
                            context, noisyReceiver,
                            IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
                            ContextCompat.RECEIVER_NOT_EXPORTED,
                        )
                        noisyRegistered = true
                    }
                } else if (noisyRegistered) {
                    context.unregisterReceiver(noisyReceiver)
                    noisyRegistered = false
                }
            }
        }
    }

    /** Playback fully over (player closed): give audio focus back to other apps. */
    fun release() {
        resumeAfterTransientLoss = false
        audio.abandonAudioFocusRequest(focusRequest)
    }
}
