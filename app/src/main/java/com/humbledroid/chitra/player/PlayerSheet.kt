package com.humbledroid.chitra.player

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.humbledroid.chitra.designsystem.Chitra
import com.humbledroid.chitra.designsystem.ChitraIconButton
import com.humbledroid.chitra.designsystem.formatSpeed
import java.util.Locale

/**
 * Layer 2: everything a power user needs, one tap away but out of sight.
 * The video keeps playing above it.
 */
@Composable
fun PlayerSheet(
    page: SheetPage,
    state: PlayerState,
    engine: PlayerEngine,
    ui: PlayerUi,
    onDismiss: () -> Unit,
) {
    var current by remember(page) { mutableStateOf(page) }
    val none = remember { MutableInteractionSource() }

    Box(
        Modifier.fillMaxSize().background(Color(0x66000000))
            .clickable(interactionSource = none, indication = null, onClick = onDismiss),
    ) {
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                .background(Color(0xF2141417))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                SheetPage.entries.forEach { p ->
                    Text(
                        p.name,
                        style = Chitra.type.title,
                        color = if (p == current) Chitra.colors.text else Chitra.colors.textFaint,
                        modifier = Modifier.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { current = p },
                    )
                }
            }
            Column(Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState())) {
                when (current) {
                    SheetPage.Subtitles -> SubtitlesPage(state, engine, ui)
                    SheetPage.Audio -> AudioPage(state, engine)
                    SheetPage.Speed -> SpeedPage(state, engine)
                }
            }
        }
    }
}

@Composable
private fun SubtitlesPage(state: PlayerState, engine: PlayerEngine, ui: PlayerUi) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { engine.addSubtitle(it) }
    }
    OptionRow("Off", selected = state.selectedSubtitleId == null) { engine.selectSubtitleTrack(null) }
    state.subtitleTracks.forEach { t ->
        OptionRow(t.label + if (t.isExternal) "  ·  file" else "", selected = t.id == state.selectedSubtitleId) {
            engine.selectSubtitleTrack(t.id)
        }
    }
    OptionRow("Load from file…", selected = false) {
        picker.launch(arrayOf("application/x-subrip", "text/*", "application/octet-stream", "*/*"))
    }
    // TODO: "Generate with on-device AI" (whisper / moonshine via sherpa-onnx) goes here.

    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Timing", style = Chitra.type.body, color = Chitra.colors.textMuted, modifier = Modifier.weight(1f))
        ChitraIconButton(Icons.Rounded.Remove, "Earlier", {
            ui.subtitleDelay -= 0.1; engine.setSubtitleDelay(ui.subtitleDelay)
        }, size = 40.dp)
        Text(
            String.format(Locale.US, "%+.1fs", ui.subtitleDelay),
            style = Chitra.type.mono, color = Chitra.colors.text,
            modifier = Modifier.padding(horizontal = 8.dp),
        )
        ChitraIconButton(Icons.Rounded.Add, "Later", {
            ui.subtitleDelay += 0.1; engine.setSubtitleDelay(ui.subtitleDelay)
        }, size = 40.dp)
    }
}

@Composable
private fun AudioPage(state: PlayerState, engine: PlayerEngine) {
    if (state.audioTracks.isEmpty()) {
        Text("No audio tracks", style = Chitra.type.body, color = Chitra.colors.textMuted)
    }
    state.audioTracks.forEach { t ->
        OptionRow(
            listOfNotNull(t.label, t.codec?.uppercase()).joinToString("  ·  "),
            selected = t.id == state.selectedAudioId,
        ) { engine.selectAudioTrack(t.id) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SpeedPage(state: PlayerState, engine: PlayerEngine) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SpeedSteps.forEach { speed ->
            val selected = speed == state.speed
            Text(
                formatSpeed(speed),
                style = Chitra.type.body,
                color = if (selected) Color.Black else Chitra.colors.text,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(if (selected) Chitra.colors.text else Chitra.colors.surfaceHigh)
                    .clickable { engine.setSpeed(speed) }
                    .padding(horizontal = 18.dp, vertical = 10.dp),
            )
        }
    }
    Spacer(Modifier.size(8.dp))
    Text(
        "Tip: hold anywhere on the video for 2×, then slide to change.",
        style = Chitra.type.label, color = Chitra.colors.textFaint,
    )
}

@Composable
private fun OptionRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label, style = Chitra.type.body,
            color = if (selected) Chitra.colors.text else Chitra.colors.textMuted,
            modifier = Modifier.weight(1f),
        )
        if (selected) Icon(Icons.Rounded.Check, null, tint = Chitra.colors.accent, modifier = Modifier.size(20.dp))
    }
}
