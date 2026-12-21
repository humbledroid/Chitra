package com.humbledroid.chitra.player

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import android.content.Context
import android.media.AudioManager
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.BrightnessMedium
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.humbledroid.chitra.designsystem.Chitra
import com.humbledroid.chitra.designsystem.GlassPill
import com.humbledroid.chitra.designsystem.formatDelta
import com.humbledroid.chitra.designsystem.formatSpeed
import com.humbledroid.chitra.designsystem.formatTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Transient feedback shown at the top-centre while a gesture runs. */
sealed interface Hud {
    data class Seek(val delta: Double, val target: Double, val duration: Double) : Hud
    data class Speed(val speed: Double, val holding: Boolean) : Hud
    data class Level(val brightness: Boolean, val value: Float) : Hud
    data class Skip(val seconds: Int, val forward: Boolean) : Hud
    data class Message(val text: String) : Hud
}

enum class SheetPage { Subtitles, Audio, Speed }

@Stable
class PlayerUi(private val scope: CoroutineScope) {
    var controlsVisible by mutableStateOf(true)
    var hud by mutableStateOf<Hud?>(null)
    var sheet by mutableStateOf<SheetPage?>(null)
    /** Non-null while scrubbing: the scrubber shows this instead of the live position. */
    var scrubTarget by mutableStateOf<Double?>(null)
    var subtitleDelay by mutableDoubleStateOf(0.0)
    /** Bumped on every interaction; restarts the auto-hide timer. */
    var interaction by mutableIntStateOf(0)

    private var hudJob: Job? = null

    fun poke() { interaction++ }
    fun toggleControls() { controlsVisible = !controlsVisible; poke() }

    fun showHud(value: Hud, autoHideMs: Long? = null) {
        hudJob?.cancel()
        hud = value
        if (autoHideMs != null) hudJob = scope.launch { delay(autoHideMs); hud = null }
    }

    fun hideHud(afterMs: Long = 0) {
        hudJob?.cancel()
        hudJob = scope.launch { delay(afterMs); hud = null }
    }
}

@Composable
fun PlayerScreen(
    vm: PlayerViewModel,
    inPip: Boolean,
    onBack: () -> Unit,
    onEnterPip: () -> Unit,
) {
    val engine = vm.engine
    val state by vm.state.collectAsStateWithLifecycle()
    val nowPlaying by vm.nowPlaying.collectAsStateWithLifecycle()
    val backgroundPlay by vm.backgroundPlay.collectAsStateWithLifecycle()
    val orientation by vm.orientation.collectAsStateWithLifecycle()
    // Android 13+: the playback notification needs permission (asked once, when turning it on).
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    vm.playlist.collectAsStateWithLifecycle().value // recompose when the queue loads
    val scope = rememberCoroutineScope()
    val ui = remember { PlayerUi(scope) }
    val haptics = LocalHapticFeedback.current
    val activity = LocalActivity.current
    val context = LocalContext.current
    val currentState by rememberUpdatedState(state)

    val handler = remember(engine) {
        GestureController(engine, ui, scope, haptics, activity, context) { currentState }
    }

    BackHandler(enabled = ui.sheet != null) { ui.sheet = null }

    // Auto-hide controls 3.5 s after the last interaction, but never while paused.
    LaunchedEffect(ui.controlsVisible, state.isPaused, ui.interaction, ui.sheet) {
        if (ui.controlsVisible && !state.isPaused && ui.sheet == null) {
            delay(3_500)
            ui.controlsVisible = false
        }
    }
    LaunchedEffect(handler) { vm.volumeKeys.collect { handler.stepVolume(it) } }
    LaunchedEffect(state.error) { state.error?.let { ui.showHud(Hud.Message(it), 3_000) } }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        VideoSurface(engine, Modifier.fillMaxSize())

        // Gesture layer sits under the controls, so buttons always win their own taps.
        Box(Modifier.fillMaxSize().playerGestures(enabled = !inPip && ui.sheet == null, handler = handler))

        if (state.isBuffering || !state.isLoaded) {
            CircularProgressIndicator(
                color = Chitra.colors.text, strokeWidth = 2.dp,
                modifier = Modifier.align(Alignment.Center).size(40.dp),
            )
        }

        if (!inPip) {
            AnimatedVisibility(
                visible = ui.controlsVisible,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.fillMaxSize(),
            ) {
                PlayerControls(
                    state = state,
                    title = nowPlaying?.title ?: state.title,
                    engine = engine,
                    ui = ui,
                    hasPrevious = vm.hasPrevious(),
                    hasNext = vm.hasNext(),
                    onPrevious = vm::previous,
                    onNext = vm::next,
                    onBack = onBack,
                    onEnterPip = onEnterPip,
                    backgroundPlay = backgroundPlay,
                    onToggleBackground = {
                        val enable = !backgroundPlay
                        vm.setBackgroundPlay(enable)
                        if (enable && Build.VERSION.SDK_INT >= 33 &&
                            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                        ) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                        ui.showHud(Hud.Message(if (enable) "Keeps playing when you leave the app" else "Background play off"), autoHideMs = 1_500)
                        ui.poke()
                    },
                    onCycleOrientation = {
                        val next = orientation.next()
                        vm.setOrientation(next)
                        ui.showHud(Hud.Message(next.label), autoHideMs = 1_200)
                        ui.poke()
                    },
                )
            }

            HudLayer(ui.hud, Modifier.align(Alignment.TopCenter).padding(top = 40.dp))

            AnimatedVisibility(visible = ui.sheet != null, enter = fadeIn(), exit = fadeOut()) {
                ui.sheet?.let { page ->
                    PlayerSheet(page = page, state = state, engine = engine, ui = ui, onDismiss = { ui.sheet = null })
                }
            }
        }
    }
}

@Composable
private fun HudLayer(hud: Hud?, modifier: Modifier) {
    AnimatedVisibility(
        visible = hud != null,
        enter = fadeIn() + scaleIn(initialScale = 0.9f),
        exit = fadeOut() + scaleOut(targetScale = 0.9f),
        modifier = modifier,
    ) {
        // Remember the last value so the exit animation still has something to show.
        val last = remember { mutableStateOf<Hud?>(null) }
        if (hud != null) last.value = hud
        val shown = last.value ?: return@AnimatedVisibility
        GlassPill {
            when (shown) {
                is Hud.Seek -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(formatDelta(shown.delta), style = Chitra.type.title, color = Chitra.colors.text)
                    Text(
                        "${formatTime(shown.target)} / ${formatTime(shown.duration)}",
                        style = Chitra.type.mono, color = Chitra.colors.textMuted,
                    )
                }
                is Hud.Speed -> {
                    Icon(Icons.Rounded.FastForward, null, tint = Chitra.colors.text, modifier = Modifier.size(18.dp))
                    Text(formatSpeed(shown.speed), style = Chitra.type.title, color = Chitra.colors.text)
                    if (shown.holding) Text("slide to change", style = Chitra.type.caption, color = Chitra.colors.textMuted)
                }
                is Hud.Level -> {
                    Icon(
                        if (shown.brightness) Icons.Rounded.BrightnessMedium else Icons.AutoMirrored.Rounded.VolumeUp,
                        null, tint = Chitra.colors.text, modifier = Modifier.size(18.dp),
                    )
                    Text("${(shown.value * 100).roundToInt()}%", style = Chitra.type.mono, color = Chitra.colors.text)
                }
                is Hud.Skip -> {
                    Icon(
                        if (shown.forward) Icons.Rounded.FastForward else Icons.Rounded.FastRewind,
                        null, tint = Chitra.colors.text, modifier = Modifier.size(18.dp),
                    )
                    Text("${shown.seconds}s", style = Chitra.type.mono, color = Chitra.colors.text)
                }
                is Hud.Message -> Text(shown.text, style = Chitra.type.label, color = Chitra.colors.text)
            }
        }
    }
}

/** Turns raw gestures into player actions. Lives as long as the screen. */
private class GestureController(
    private val engine: PlayerEngine,
    private val ui: PlayerUi,
    private val scope: CoroutineScope,
    private val haptics: HapticFeedback,
    private val activity: Activity?,
    context: Context,
    private val state: () -> PlayerState,
) : PlayerGestureHandler {

    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val resolver = context.contentResolver

    // Taps
    private var pendingTap: Job? = null
    private var lastTapAt = 0L
    private var lastTapForward: Boolean? = null
    private var skipStreakUntil = 0L
    private var skipTotal = 0

    override fun onTap(position: Offset, size: IntSize) {
        val now = SystemClock.uptimeMillis()
        val third = size.width / 3f
        val forward: Boolean? = when {
            position.x < third -> false
            position.x > third * 2 -> true
            else -> null
        }
        pendingTap?.cancel()

        // Centre: toggle at once, no double-tap wait.
        if (forward == null) {
            ui.toggleControls()
            lastTapForward = null
            return
        }

        val sameSide = forward == lastTapForward
        val inStreak = sameSide && now < skipStreakUntil
        if (inStreak || (sameSide && now - lastTapAt < DOUBLE_TAP_MS)) {
            // Double tap, or another tap continuing a streak: skip 10 s more.
            skipTotal = if (inStreak) skipTotal + SKIP_SEC else SKIP_SEC
            engine.seekRelative(if (forward) SKIP_SEC.toDouble() else -SKIP_SEC.toDouble())
            ui.showHud(Hud.Skip(skipTotal, forward), autoHideMs = STREAK_MS)
            skipStreakUntil = now + STREAK_MS
            haptics.performHapticFeedback(HapticFeedbackType.VirtualKey)
        } else {
            // Might be the first half of a double tap: wait before toggling controls.
            pendingTap = scope.launch { delay(DOUBLE_TAP_MS); ui.toggleControls() }
        }
        lastTapAt = now
        lastTapForward = forward
    }

    // Scrub
    private var scrubFrom = 0.0
    private var scrubTo = 0.0
    private var resumeAfterScrub = false
    private var lastPreviewSeekAt = 0L

    override fun onScrubStart() {
        pendingTap?.cancel()
        scrubFrom = engine.positionSec()
        scrubTo = scrubFrom
        resumeAfterScrub = !state().isPaused
        engine.pause() // paused frames make the keyframe previews readable
        ui.scrubTarget = scrubFrom
        ui.poke()
    }

    override fun onScrub(fraction: Float) {
        val duration = state().durationSec
        if (duration <= 0) return
        // A full-width swipe covers up to 3 minutes (or the whole clip if shorter).
        val span = duration.coerceAtMost(180.0)
        scrubTo = (scrubFrom + fraction * span).coerceIn(0.0, duration)
        ui.scrubTarget = scrubTo
        ui.showHud(Hud.Seek(scrubTo - scrubFrom, scrubTo, duration))
        val now = SystemClock.uptimeMillis()
        if (now - lastPreviewSeekAt > PREVIEW_SEEK_MS) {
            lastPreviewSeekAt = now
            engine.seekPreview(scrubTo)
        }
    }

    override fun onScrubEnd() {
        engine.seekExact(scrubTo)
        if (resumeAfterScrub) engine.play()
        ui.scrubTarget = null
        ui.hideHud(afterMs = 400)
        ui.poke()
    }

    // Speed hold
    private var speedBeforeHold = 1.0
    private var pausedBeforeHold = false
    private var holdIndex = HoldSpeedIndex

    override fun onHoldStart() {
        pendingTap?.cancel()
        val s = state()
        speedBeforeHold = s.speed
        pausedBeforeHold = s.isPaused
        holdIndex = HoldSpeedIndex
        engine.setSpeed(SpeedSteps[holdIndex])
        if (pausedBeforeHold) engine.play()
        ui.showHud(Hud.Speed(SpeedSteps[holdIndex], holding = true))
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
    }

    override fun onHoldStep(steps: Int) {
        val index = (HoldSpeedIndex + steps).coerceIn(0, SpeedSteps.lastIndex)
        if (index == holdIndex) return
        holdIndex = index
        engine.setSpeed(SpeedSteps[index])
        ui.showHud(Hud.Speed(SpeedSteps[index], holding = true))
        haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
    }

    override fun onHoldEnd() {
        // Hold speed is temporary; the speed sheet sets it permanently.
        engine.setSpeed(speedBeforeHold)
        if (pausedBeforeHold) engine.pause()
        ui.hideHud()
    }

    // Brightness / volume
    private var levelIsBrightness = false
    private var levelStart = 0f

    override fun onVerticalStart(leftHalf: Boolean) {
        pendingTap?.cancel()
        levelIsBrightness = leftHalf
        levelStart = if (leftHalf) currentBrightness() else currentVolume()
    }

    override fun onVertical(fraction: Float) {
        // Travelling ~80% of the screen height covers the full range.
        val value = (levelStart + fraction * 1.25f).coerceIn(0f, 1f)
        if (levelIsBrightness) setBrightness(value) else setVolume(value)
        ui.showHud(Hud.Level(levelIsBrightness, value))
    }

    override fun onVerticalEnd() = ui.hideHud(afterMs = 600)

    private fun currentBrightness(): Float {
        val own = activity?.window?.attributes?.screenBrightness ?: -1f
        if (own >= 0f) return own
        val system = runCatching { Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS) }.getOrDefault(128)
        return system / 255f
    }

    /** Only this window's brightness changes; the system setting is left alone. */
    private fun setBrightness(value: Float) {
        val window = activity?.window ?: return
        window.attributes = window.attributes.apply { screenBrightness = value.coerceAtLeast(0.01f) }
    }

    /** One hardware-key step. Flags = 0 keeps the system volume panel hidden. */
    fun stepVolume(direction: Int) {
        audio.adjustStreamVolume(
            AudioManager.STREAM_MUSIC,
            if (direction > 0) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER,
            0,
        )
        ui.showHud(Hud.Level(brightness = false, value = currentVolume()), autoHideMs = 900)
    }

    private fun currentVolume(): Float {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        return audio.getStreamVolume(AudioManager.STREAM_MUSIC) / max.toFloat()
    }

    private fun setVolume(value: Float) {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, (value * max).roundToInt(), 0)
    }

    // Pinch: zoom in → Fill (crop to screen), zoom out → Fit (whole picture).
    override fun onPinchEnd(totalScale: Float) {
        val mode = when {
            totalScale > 1.12f -> FitMode.Fill
            totalScale < 0.89f -> FitMode.Fit
            else -> return
        }
        engine.setFitMode(mode)
        ui.showHud(Hud.Message(mode.label), autoHideMs = 900)
        haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
    }

    private companion object {
        const val DOUBLE_TAP_MS = 280L
        const val STREAK_MS = 700L
        const val SKIP_SEC = 10
        const val PREVIEW_SEEK_MS = 90L
    }
}
