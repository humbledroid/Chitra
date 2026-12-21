package com.humbledroid.chitra.library

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material.icons.rounded.ViewAgenda
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.humbledroid.chitra.designsystem.Chitra
import com.humbledroid.chitra.designsystem.ChitraIconButton
import com.humbledroid.chitra.designsystem.ChitraSheet
import com.humbledroid.chitra.designsystem.ChoiceTile
import com.humbledroid.chitra.designsystem.SettingRow
import com.humbledroid.chitra.designsystem.SheetAction
import com.humbledroid.chitra.designsystem.SheetTitle
import com.humbledroid.chitra.designsystem.WatchProgress
import com.humbledroid.chitra.designsystem.formatBytes
import com.humbledroid.chitra.designsystem.formatTime
import com.humbledroid.chitra.media.Library
import com.humbledroid.chitra.media.Video
import com.humbledroid.chitra.media.VideoFolder
import com.humbledroid.chitra.media.VideoThumbnail

@Composable
fun LibraryScreen(
    library: Library,
    view: LibraryView,
    continueWatching: List<ContinueItem>,
    onOpenFolder: (VideoFolder) -> Unit,
    onPlay: (Video) -> Unit,
    onOpenViewOptions: () -> Unit,
    onSecretGesture: () -> Unit,
) {
    val totalVideos = library.folders.sumOf { it.videoCount }
    val columns = when (view.layout) {
        LibraryLayout.Cards -> GridCells.Adaptive(168.dp)
        LibraryLayout.Grid -> GridCells.Adaptive(112.dp)
        LibraryLayout.Compact -> GridCells.Adaptive(84.dp)
        LibraryLayout.List -> GridCells.Fixed(1)
    }
    val list = view.layout == LibraryLayout.List

    LazyVerticalGrid(
        columns = columns,
        modifier = Modifier.fillMaxSize().background(Chitra.colors.background),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 32.dp),
        horizontalArrangement = Arrangement.spacedBy(if (view.layout == LibraryLayout.Compact) 10.dp else 14.dp),
        verticalArrangement = Arrangement.spacedBy(if (list) 2.dp else 20.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Row(
                Modifier.windowInsetsPadding(WindowInsets.safeDrawing).padding(top = 24.dp, bottom = if (list) 12.dp else 0.dp),
                verticalAlignment = Alignment.Top,
            ) {
                // Long-press the title: the vault's (intentionally undiscoverable) entrance.
                Column(Modifier.weight(1f).pointerInput(Unit) { detectTapGestures(onLongPress = { onSecretGesture() }) }) {
                    Text("Library", style = Chitra.type.display, color = Chitra.colors.text)
                    if (library.loaded) {
                        Text(
                            "${library.folders.size} folders · $totalVideos videos",
                            style = Chitra.type.label, color = Chitra.colors.textMuted,
                        )
                    }
                }
                ChitraIconButton(Icons.Rounded.Tune, "View options", onOpenViewOptions, background = Chitra.colors.surface)
            }
        }

        if (continueWatching.isNotEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(bottom = if (list) 16.dp else 0.dp)) {
                    SectionLabel("Continue watching")
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(end = 20.dp)) {
                        items(continueWatching, key = { it.video.id }) { ContinueCard(it, view.showPreviews, onPlay) }
                    }
                }
            }
            item(span = { GridItemSpan(maxLineSpan) }) { SectionLabel("Folders") }
        }

        items(library.folders, key = { it.id }) { folder ->
            when (view.layout) {
                LibraryLayout.Cards -> FolderCard(folder, view.showPreviews) { onOpenFolder(folder) }
                LibraryLayout.Grid -> FolderTile(folder, view.showPreviews, showMeta = true) { onOpenFolder(folder) }
                LibraryLayout.Compact -> FolderTile(folder, view.showPreviews, showMeta = false) { onOpenFolder(folder) }
                LibraryLayout.List -> FolderRow(folder, view.showPreviews) { onOpenFolder(folder) }
            }
        }

        if (library.loaded && library.folders.isEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) { EmptyLibrary() }
        }
    }
}

@Composable
fun ViewOptionsSheet(view: LibraryView, onChange: (LibraryView) -> Unit, onOpenStorage: () -> Unit, onDismiss: () -> Unit) {
    ChitraSheet(onDismiss) {
        SheetTitle("View")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LibraryLayout.entries.forEach { layout ->
                ChoiceTile(
                    icon = layout.icon,
                    label = layout.label,
                    selected = view.layout == layout,
                    modifier = Modifier.weight(1f),
                ) { onChange(view.copy(layout = layout)) }
            }
        }
        SettingRow(
            label = "Show previews",
            description = "Off shows plain icons instead of frames from your videos",
            checked = view.showPreviews,
        ) { onChange(view.copy(showPreviews = !view.showPreviews)) }
        SheetAction(Icons.Rounded.FolderOpen, "Storage access") { onOpenStorage() }
        Spacer(Modifier.height(8.dp))
    }
}

private val LibraryLayout.icon: ImageVector
    get() = when (this) {
        LibraryLayout.Cards -> Icons.Rounded.ViewAgenda
        LibraryLayout.Grid -> Icons.Rounded.GridView
        LibraryLayout.Compact -> Icons.Rounded.Apps
        LibraryLayout.List -> Icons.AutoMirrored.Rounded.ViewList
    }

@Composable
private fun SectionLabel(text: String) =
    Text(text.uppercase(), style = Chitra.type.caption, color = Chitra.colors.textMuted)

/** A video frame when previews are on, otherwise a quiet glyph. */
@Composable
fun MediaArt(videoId: Long, showPreview: Boolean, modifier: Modifier, glyph: ImageVector, glyphSize: Dp = 28.dp) {
    if (showPreview) {
        VideoThumbnail(videoId, modifier)
    } else {
        Box(modifier.background(Chitra.colors.surfaceHigh), contentAlignment = Alignment.Center) {
            Icon(glyph, null, tint = Chitra.colors.textFaint, modifier = Modifier.size(glyphSize))
        }
    }
}

private fun videoCount(n: Int) = if (n == 1) "1 video" else "$n videos"

private fun folderMeta(folder: VideoFolder) =
    "${videoCount(folder.videoCount)} · ${formatBytes(folder.totalBytes)}"

@Composable
private fun FolderCard(folder: VideoFolder, showPreview: Boolean, onClick: () -> Unit) {
    Column(
        Modifier.clickable(interactionSource = null, indication = null, onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 10f).clip(RoundedCornerShape(18.dp))) {
            MediaArt(folder.coverVideoId, showPreview, Modifier.fillMaxSize(), Icons.Rounded.Folder, 40.dp)
            if (showPreview) {
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.45f to Color.Transparent, 1f to Color(0xCC000000))))
                Row(
                    Modifier.align(Alignment.BottomStart).padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(Icons.Rounded.Folder, null, tint = Chitra.colors.text, modifier = Modifier.size(16.dp))
                    Text("${folder.videoCount}", style = Chitra.type.mono, color = Chitra.colors.text)
                }
            }
        }
        Column(Modifier.padding(horizontal = 4.dp)) {
            Text(folder.name, style = Chitra.type.body, color = Chitra.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                if (showPreview) "${formatTime(folder.totalDurationMs / 1000.0)} · ${formatBytes(folder.totalBytes)}" else folderMeta(folder),
                style = Chitra.type.label, color = Chitra.colors.textMuted,
            )
        }
    }
}

@Composable
private fun FolderTile(folder: VideoFolder, showPreview: Boolean, showMeta: Boolean, onClick: () -> Unit) {
    Column(
        Modifier.clickable(interactionSource = null, indication = null, onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        MediaArt(
            folder.coverVideoId, showPreview,
            Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(if (showMeta) 16.dp else 14.dp)),
            Icons.Rounded.Folder, if (showMeta) 34.dp else 26.dp,
        )
        Column(Modifier.padding(horizontal = 2.dp)) {
            Text(
                folder.name,
                style = if (showMeta) Chitra.type.body else Chitra.type.caption,
                color = Chitra.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (showMeta) Text(videoCount(folder.videoCount), style = Chitra.type.caption, color = Chitra.colors.textMuted)
        }
    }
}

@Composable
private fun FolderRow(folder: VideoFolder, showPreview: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        MediaArt(folder.coverVideoId, showPreview, Modifier.size(52.dp).clip(RoundedCornerShape(12.dp)), Icons.Rounded.Folder, 24.dp)
        Column(Modifier.weight(1f)) {
            Text(folder.name, style = Chitra.type.body, color = Chitra.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(folderMeta(folder), style = Chitra.type.label, color = Chitra.colors.textMuted)
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = Chitra.colors.textFaint)
    }
}

@Composable
private fun ContinueCard(item: ContinueItem, showPreview: Boolean, onPlay: (Video) -> Unit) {
    Column(
        // Only the image is rounded; clipping the whole card cut off the text below it.
        Modifier.width(220.dp).clickable(interactionSource = null, indication = null) { onPlay(item.video) },
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(14.dp))) {
            MediaArt(item.video.id, showPreview, Modifier.fillMaxSize(), Icons.Rounded.PlayArrow, 34.dp)
            WatchProgress(item.progress.fraction, Modifier.align(Alignment.BottomStart))
        }
        Text(
            item.video.title, style = Chitra.type.label, color = Chitra.colors.text,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 2.dp),
        )
        Text(
            "${formatTime(item.progress.durationSec - item.progress.positionSec)} left",
            style = Chitra.type.caption, color = Chitra.colors.textMuted, modifier = Modifier.padding(horizontal = 2.dp),
        )
    }
}

@Composable
private fun EmptyLibrary() {
    Column(
        Modifier.fillMaxWidth().padding(top = 80.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(Icons.Rounded.VideoLibrary, null, tint = Chitra.colors.textFaint, modifier = Modifier.size(48.dp))
        Text("No videos yet", style = Chitra.type.title, color = Chitra.colors.text)
        Text(
            "Videos you download or record will show up here, grouped by folder.",
            style = Chitra.type.label, color = Chitra.colors.textMuted,
        )
    }
}
