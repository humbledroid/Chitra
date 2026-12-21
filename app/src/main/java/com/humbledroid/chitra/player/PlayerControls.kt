package com.humbledroid.chitra.player

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.HeadsetOff
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.humbledroid.chitra.designsystem.Chitra
import com.humbledroid.chitra.designsystem.ChitraIconButton
import com.humbledroid.chitra.designsystem.formatSpeed
import com.humbledroid.chitra.designsystem.formatTime
import kotlinx.coroutines.delay

/**
 * Layer 1: the Netflix-simple overlay. Everything advanced lives one tap deeper
 * in [PlayerSheet]. Position is polled at 4 Hz only while this is on screen.
 */
@Composable
fun PlayerControls(
    state: PlayerState,
    title: String,
    engine: PlayerEngine,
    ui: PlayerUi,
    hasPrevious: Boolean,
    hasNext: Boolean,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onBack: () -> Unit,
    onEnterPip: () -> Unit,
    backgroundPlay: Boolean,
    onToggleBackground: () -> Unit,
    onCycleOrientation: () -> Unit,
) {
    val livePosition by produceState(engine.positionSec(), engine) {
        while (true) {
            value = engine.positionSec()
            delay(250)
        }
    }
    var scrubberDrag by remember { mutableStateOf<Double?>(null) }
    val position = scrubberDrag ?: ui.scrubTarget ?: livePosition
    var showRemaining by remember { mutableStateOf(true) }

    Box(Modifier.fillMaxSize()) {
        // Scrims: gradients, not bars, so the picture keeps breathing.
        Box(
            Modifier.fillMaxWidth().height(150.dp).align(Alignment.TopCenter)
                .background(Brush.verticalGradient(listOf(Color(0xB3000000), Color.Transparent))),
        )
        Box(
            Modifier.fillMaxWidth().height(200.dp).align(Alignment.BottomCenter)
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000)))),
        )

        // Top bar
        Row(
            Modifier.fillMaxWidth().align(Alignment.TopCenter)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ChitraIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onBack)
            Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                Text(title, style = Chitra.type.title, color = Chitra.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val meta = listOfNotNull(
                        state.videoHeight.takeIf { it > 0 }?.let { "${it}p" },
                        state.fps.takeIf { it > 0 }?.let { "${it.toInt()} fps" },
                    ).joinToString(" · ")
                    if (meta.isNotEmpty()) Text(meta, style = Chitra.type.caption, color = Chitra.colors.textMuted)
                    if (state.isLoaded) {
                        // Tap to switch decoders: handy when a file stutters or shows artifacts.
                        val hw = state.isHardwareDecoding
                        Text(
                            if (hw) "HW" else "SW",
                            style = Chitra.type.caption,
                            color = if (hw) Color.Black else Chitra.colors.text,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(if (hw) Chitra.colors.text else Color(0x33FFFFFF))
                                .clickable {
                                    engine.setHardwareDecoding(!hw)
                                    ui.showHud(Hud.Message(if (hw) "Software decoding" else "Hardware decoding"), autoHideMs = 1_200)
                                    ui.poke()
                                }
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
            }
            ChitraIconButton(Icons.Rounded.ScreenRotation, "Orientation", onCycleOrientation)
            ChitraIconButton(
                if (backgroundPlay) Icons.Rounded.Headphones else Icons.Rounded.HeadsetOff,
                if (backgroundPlay) "Background play on" else "Background play off",
                onToggleBackground,
                tint = if (backgroundPlay) Chitra.colors.accent else Chitra.colors.text,
            )
            ChitraIconButton(Icons.Rounded.PictureInPictureAlt, "Picture in picture", onEnterPip)
        }

        // Centre transport
        Row(
            Modifier.align(Alignment.Center),
            horizontalArrangement = Arrangement.spacedBy(36.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ChitraIconButton(Icons.Rounded.Replay10, "Back 10 seconds", { engine.seekRelative(-10.0); ui.poke() }, size = 52.dp, iconSize = 32.dp)
            ChitraIconButton(
                if (state.isPaused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                if (state.isPaused) "Play" else "Pause",
                { engine.togglePause(); ui.poke() },
                size = 76.dp, iconSize = 44.dp, background = Color(0x33FFFFFF),
            )
            ChitraIconButton(Icons.Rounded.Forward10, "Forward 10 seconds", { engine.seekRelative(10.0); ui.poke() }, size = 52.dp, iconSize = 32.dp)
        }

        // Bottom: time, scrubber, actions
        Column(
            Modifier.fillMaxWidth().align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 20.dp, vertical = 8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(formatTime(position), style = Chitra.type.mono, color = Chitra.colors.text)
                Spacer(Modifier.weight(1f))
                Text(
                    if (showRemaining) "−" + formatTime(state.durationSec - position) else formatTime(state.durationSec),
                    style = Chitra.type.mono,
                    color = Chitra.colors.textMuted,
                    modifier = Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() }, indication = null,
                    ) { showRemaining = !showRemaining },
                )
            }
            Scrubber(
                position = position,
                duration = state.durationSec,
                chapters = state.chapters,
                onSeek = { scrubberDrag = it; engine.seekPreview(it); ui.poke() },
                onSeekEnd = { engine.seekExact(it); scrubberDrag = null; ui.poke() },
            )
            Row(
                Modifier.fillMaxWidth().padding(top = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                ActionChip(Icons.Rounded.Subtitles, "Subtitles") { ui.sheet = SheetPage.Subtitles }
                ActionChip(Icons.Rounded.Audiotrack, "Audio") { ui.sheet = SheetPage.Audio }
                ActionChip(Icons.Rounded.Speed, formatSpeed(state.speed)) { ui.sheet = SheetPage.Speed }
                ActionChip(Icons.Rounded.AspectRatio, state.fitMode.label) {
                    val next = state.fitMode.next()
                    engine.setFitMode(next)
                    ui.showHud(Hud.Message(next.label), autoHideMs = 900)
                    ui.poke()
                }
                Spacer(Modifier.weight(1f))
                if (hasPrevious) ChitraIconButton(Icons.Rounded.SkipPrevious, "Previous", onPrevious)
                if (hasNext) ChitraIconButton(Icons.Rounded.SkipNext, "Next", onNext)
            }
        }
    }
}

@Composable
private fun ActionChip(icon: ImageVector, label: String, onClick: () -> Unit) {
    Row(
        Modifier
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(icon, null, tint = Chitra.colors.text, modifier = Modifier.size(20.dp))
        Text(label, style = Chitra.type.label, color = Chitra.colors.text)
    }
}

/**
 * Thin when idle, thickens under the finger. Chapter boundaries show as gaps.
 * Seeks to keyframes while dragging and lands exactly on release.
 */
@Composable
private fun Scrubber(
    position: Double,
    duration: Double,
    chapters: List<Double>,
    onSeek: (Double) -> Unit,
    onSeekEnd: (Double) -> Unit,
) {
    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    val trackHeight by animateDpAsState(if (dragging) 6.dp else 3.dp, label = "track")
    val thumb by animateDpAsState(if (dragging) 18.dp else 12.dp, label = "thumb")
    val accent = Chitra.colors.accent
    val fraction = if (dragging) dragFraction
    else if (duration > 0) (position / duration).toFloat().coerceIn(0f, 1f) else 0f

    Canvas(
        Modifier
            .fillMaxWidth()
            .height(32.dp)
            .pointerInput(duration) {
                if (duration <= 0) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown()
                    dragging = true
                    dragFraction = (down.position.x / size.width).coerceIn(0f, 1f)
                    onSeek(dragFraction * duration)
                    down.consume()
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        change.consume()
                        if (!change.pressed) break
                        dragFraction = (change.position.x / size.width).coerceIn(0f, 1f)
                        onSeek(dragFraction * duration)
                    }
                    dragging = false
                    onSeekEnd(dragFraction * duration)
                }
            },
    ) {
        val h = trackHeight.toPx()
        val y = size.height / 2 - h / 2
        val radius = CornerRadius(h / 2)
        drawRoundRect(Color(0x40FFFFFF), Offset(0f, y), Size(size.width, h), radius)
        drawRoundRect(accent, Offset(0f, y), Size(size.width * fraction, h), radius)
        if (duration > 0) {
            val gap = 2.dp.toPx()
            chapters.filter { it > 0 && it < duration }.forEach { t ->
                val x = (t / duration).toFloat() * size.width
                drawRect(Color.Black, Offset(x - gap / 2, y), Size(gap, h))
            }
        }
        drawCircle(Color.White, thumb.toPx() / 2, Offset(size.width * fraction, size.height / 2))
    }
}
