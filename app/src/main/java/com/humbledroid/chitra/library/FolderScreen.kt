package com.humbledroid.chitra.library

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material3.Icon
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.humbledroid.chitra.designsystem.Badge
import com.humbledroid.chitra.designsystem.Chitra
import com.humbledroid.chitra.designsystem.ChitraIconButton
import com.humbledroid.chitra.designsystem.WatchProgress
import com.humbledroid.chitra.designsystem.formatBytes
import com.humbledroid.chitra.designsystem.formatTime
import com.humbledroid.chitra.media.Progress
import com.humbledroid.chitra.media.Video
import com.humbledroid.chitra.media.VideoFolder

@Composable
fun FolderScreen(
    folder: VideoFolder,
    videos: List<Video>,
    progress: Map<String, Progress>,
    showPreviews: Boolean,
    selected: Set<Long>,
    onBack: () -> Unit,
    onPlay: (Video) -> Unit,
    onToggleSelect: (Video) -> Unit,
    onSelectAll: () -> Unit,
    onClearSelection: () -> Unit,
    onVaultSelected: () -> Unit,
    onDeleteSelected: () -> Unit,
) {
    val selecting = selected.isNotEmpty()
    Box(Modifier.fillMaxSize().background(Chitra.colors.background)) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
            item {
                Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing).padding(start = 8.dp, end = 20.dp, top = 8.dp)) {
                    ChitraIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onBack)
                    Column(Modifier.padding(start = 12.dp, top = 8.dp, bottom = 16.dp)) {
                        Text(folder.name, style = Chitra.type.display, color = Chitra.colors.text, maxLines = 2)
                        Text(
                            "${if (folder.videoCount == 1) "1 video" else "${folder.videoCount} videos"} · ${formatBytes(folder.totalBytes)}  ·  ${folder.path}",
                            style = Chitra.type.label, color = Chitra.colors.textMuted,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            items(videos, key = { it.id }) { video ->
                VideoRow(
                    video = video,
                    progress = progress[video.uri.toString()],
                    showPreview = showPreviews,
                    selecting = selecting,
                    isSelected = video.id in selected,
                    // While selecting, a tap toggles; otherwise it plays. Long-press always selects.
                    onClick = { if (selecting) onToggleSelect(video) else onPlay(video) },
                    onLongPress = { onToggleSelect(video) },
                )
            }
        }

        // Selection bar replaces the header while anything is selected.
        AnimatedVisibility(visible = selecting, enter = fadeIn(), exit = fadeOut()) {
            Row(
                Modifier.fillMaxWidth().background(Chitra.colors.surface)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ChitraIconButton(Icons.Rounded.Close, "Cancel selection", onClearSelection)
                Text(
                    "${selected.size} selected", style = Chitra.type.title, color = Chitra.colors.text,
                    modifier = Modifier.weight(1f).padding(start = 8.dp),
                )
                ChitraIconButton(Icons.Rounded.SelectAll, "Select all", onSelectAll)
                ChitraIconButton(Icons.Rounded.Lock, "Move to vault", onVaultSelected)
                ChitraIconButton(Icons.Rounded.Delete, "Delete", onDeleteSelected, tint = Color(0xFFFF6B6B))
            }
        }
    }
}

@Composable
private fun VideoRow(
    video: Video,
    progress: Progress?,
    showPreview: Boolean,
    selecting: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit,
    onLongPress: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth()
            .background(if (isSelected) Chitra.colors.surface else Color.Transparent)
            .pointerInput(video.id) { detectTapGestures(onTap = { onClick() }, onLongPress = { onLongPress() }) }
            .padding(horizontal = 20.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(width = 136.dp, height = 77.dp).clip(RoundedCornerShape(12.dp))) {
            MediaArt(video.id, showPreview, Modifier.fillMaxSize(), Icons.Rounded.PlayArrow)
            Badge(formatTime(video.durationMs / 1000.0), Modifier.align(Alignment.BottomEnd).padding(6.dp))
            if (progress != null && progress.positionSec > 5) {
                WatchProgress(progress.fraction, Modifier.align(Alignment.BottomStart))
            }
            if (selecting) {
                Icon(
                    if (isSelected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                    if (isSelected) "Selected" else "Not selected",
                    tint = if (isSelected) Chitra.colors.accent else Color.White,
                    modifier = Modifier.align(Alignment.TopStart).padding(6.dp).size(24.dp)
                        .background(Color(0x66000000), CircleShape),
                )
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(video.title, style = Chitra.type.body, color = Chitra.colors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(video.resolutionLabel, video.extension.ifEmpty { null }, formatBytes(video.sizeBytes)).joinToString(" · "),
                style = Chitra.type.label, color = Chitra.colors.textMuted,
            )
        }
    }
}
