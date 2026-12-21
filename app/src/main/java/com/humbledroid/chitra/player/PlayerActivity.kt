package com.humbledroid.chitra.player

import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.OpenableColumns
import android.util.Rational
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.humbledroid.chitra.designsystem.ChitraTheme
import com.humbledroid.chitra.media.Video
import com.humbledroid.chitra.playback.NowPlaying
import com.humbledroid.chitra.playback.OrientationMode
import com.humbledroid.chitra.playback.PlaybackService
import com.humbledroid.chitra.media.VaultItem
import java.io.File
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class PlayerActivity : ComponentActivity() {

    private val vm: PlayerViewModel by viewModels()
    private var inPip by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        hideSystemBars()
        handleIntent(intent)

        setContent {
            ChitraTheme {
                PlayerScreen(
                    vm = vm,
                    inPip = inPip,
                    onBack = ::finish,
                    onEnterPip = ::enterPip,
                )
            }
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    // Keep the screen awake only while actually playing.
                    vm.state.map { it.isPaused }.distinctUntilChanged().collect { paused ->
                        if (paused) window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                        else window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                        updatePipParams()
                    }
                }
                launch { vm.backgroundPlay.collect { updatePipParams() } }
                launch {
                    // Orientation: the user's choice, or (Auto) the video's own shape.
                    combine(
                        vm.orientation,
                        vm.state.map { it.videoWidth to it.videoHeight }.distinctUntilChanged(),
                    ) { mode, size -> mode to size }.collect { (mode, size) ->
                        val (w, h) = size
                        requestedOrientation = when (mode) {
                            OrientationMode.Landscape -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                            OrientationMode.Portrait -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                            OrientationMode.Sensor -> ActivityInfo.SCREEN_ORIENTATION_FULL_USER
                            OrientationMode.Auto -> when {
                                w <= 0 || h <= 0 -> requestedOrientation // not known yet: stay put
                                w >= h -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                                else -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                            }
                        }
                        updatePipParams()
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent) {
        val uri = intent.data
            ?: intent.getStringExtra(EXTRA_PATH)?.let { Uri.fromFile(File(it)) }
            ?: return
        // Vault videos: no screenshots, screen recording or recents preview.
        if (intent.getBooleanExtra(EXTRA_SECURE, false)) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        vm.open(
            NowPlaying(
                uri = uri,
                title = intent.getStringExtra(EXTRA_TITLE) ?: displayName(uri),
                videoId = intent.getLongExtra(EXTRA_VIDEO_ID, -1).takeIf { it >= 0 },
                folderId = intent.getLongExtra(EXTRA_FOLDER_ID, -1).takeIf { it >= 0 },
            ),
        )
    }

    private fun displayName(uri: Uri): String = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull()?.substringBeforeLast('.') ?: uri.lastPathSegment ?: "Video"

    private fun hideSystemBars() {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    // region Picture-in-picture

    private fun pipParams(): PictureInPictureParams {
        val s = vm.state.value
        val builder = PictureInPictureParams.Builder()
        if (s.videoWidth > 0 && s.videoHeight > 0) {
            val ratio = (s.videoWidth.toFloat() / s.videoHeight).coerceIn(1 / 2.39f, 2.39f)
            builder.setAspectRatio(Rational((ratio * 1000).toInt(), 1000))
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setAutoEnterEnabled(!s.isPaused && !vm.backgroundPlay.value)
            builder.setSeamlessResizeEnabled(true)
        }
        return builder.build()
    }

    private fun updatePipParams() = runCatching { setPictureInPictureParams(pipParams()) }

    private fun enterPip() {
        runCatching { enterPictureInPictureMode(pipParams()) }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (vm.backgroundPlay.value) {
            // Background play wins over picture-in-picture: the user asked for audio on the go.
            startBackgroundPlaybackIfNeeded()
            return
        }
        // Android 12+ uses auto-enter (smoother animation); older versions need this.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && !vm.state.value.isPaused) enterPip()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPip = isInPictureInPictureMode
    }

    // endregion

    // Volume keys: we change the volume ourselves (no system panel) and show our own HUD.
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean = when (keyCode) {
        KeyEvent.KEYCODE_VOLUME_UP -> { vm.onVolumeKey(+1); true }
        KeyEvent.KEYCODE_VOLUME_DOWN -> { vm.onVolumeKey(-1); true }
        else -> super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean = when (keyCode) {
        KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN -> true
        else -> super.onKeyUp(keyCode, event)
    }

    /** Background play applies: user wants it, something is playing, and we're not just closing. */
    private fun shouldPlayInBackground() =
        vm.backgroundPlay.value && !isFinishing && !isChangingConfigurations && !vm.state.value.isPaused

    /**
     * Android 12+ only lets an app start a foreground service while it's still in the
     * foreground, so start it on the way out (Home/Recents, or screen turning off),
     * not in onStop when it's already too late.
     */
    private fun startBackgroundPlaybackIfNeeded() {
        if (shouldPlayInBackground() && !PlaybackService.running) {
            runCatching { PlaybackService.start(this) }
        }
    }

    override fun onPause() {
        super.onPause()
        val screenTurningOff = !getSystemService(PowerManager::class.java).isInteractive
        if (screenTurningOff) startBackgroundPlaybackIfNeeded()
    }

    override fun onResume() {
        super.onResume()
        // Back on screen: video on again, the notification goes away.
        vm.engine.setVideoEnabled(true)
        PlaybackService.stop(this)
    }

    override fun onStop() {
        super.onStop()
        vm.saveProgress()
        if (isInPictureInPictureMode || isChangingConfigurations) return
        if (shouldPlayInBackground() && PlaybackService.running) {
            vm.engine.setVideoEnabled(false) // nobody sees it: don't decode it
        } else {
            vm.engine.pause()
        }
    }

    companion object {
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_VIDEO_ID = "video_id"
        private const val EXTRA_FOLDER_ID = "folder_id"
        private const val EXTRA_PATH = "path"
        private const val EXTRA_SECURE = "secure"

        fun intent(context: Context, video: Video) = Intent(context, PlayerActivity::class.java)
            .setData(video.uri)
            .putExtra(EXTRA_TITLE, video.title)
            .putExtra(EXTRA_VIDEO_ID, video.id)
            .putExtra(EXTRA_FOLDER_ID, video.folderId)

        /** Vault files are app-private paths; passed as an extra (file:// data would be refused). */
        fun vaultIntent(context: Context, item: VaultItem) = Intent(context, PlayerActivity::class.java)
            .putExtra(EXTRA_PATH, item.file.absolutePath)
            .putExtra(EXTRA_TITLE, item.title)
            .putExtra(EXTRA_SECURE, true)
    }
}
