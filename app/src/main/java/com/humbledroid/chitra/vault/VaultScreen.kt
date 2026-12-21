package com.humbledroid.chitra.vault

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
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.humbledroid.chitra.designsystem.Chitra
import com.humbledroid.chitra.designsystem.ChitraIconButton
import com.humbledroid.chitra.designsystem.formatBytes
import com.humbledroid.chitra.media.Vault
import com.humbledroid.chitra.media.VaultItem
import com.humbledroid.chitra.media.VaultThumbnail

@Composable
fun VaultScreen(
    vault: Vault,
    items: List<VaultItem>,
    showPreviews: Boolean,
    onBack: () -> Unit,
    onPlay: (VaultItem) -> Unit,
    onLongPress: (VaultItem) -> Unit,
) {
    LazyColumn(
        Modifier.fillMaxSize().background(Chitra.colors.background),
        contentPadding = PaddingValues(bottom = 32.dp),
    ) {
        item {
            Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing).padding(start = 8.dp, end = 20.dp, top = 8.dp)) {
                ChitraIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Lock and close", onBack)
                Row(
                    Modifier.padding(start = 12.dp, top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("Vault", style = Chitra.type.display, color = Chitra.colors.text)
                    Icon(Icons.Rounded.Lock, null, tint = Chitra.colors.accent, modifier = Modifier.size(26.dp))
                }
                Text(
                    "${items.size} videos · ${formatBytes(items.sumOf { it.sizeBytes })}",
                    style = Chitra.type.label, color = Chitra.colors.textMuted,
                    modifier = Modifier.padding(start = 12.dp),
                )
                Text(
                    "Hidden from your gallery and other apps. Uninstalling Chitra deletes these videos: restore them first.",
                    style = Chitra.type.label, color = Chitra.colors.textMuted,
                    modifier = Modifier.padding(start = 12.dp, top = 16.dp, bottom = 16.dp)
                        .clip(RoundedCornerShape(14.dp)).background(Chitra.colors.surface).padding(14.dp),
                )
            }
        }
        if (items.isEmpty()) {
            item {
                Text(
                    "Empty. In any folder, long-press a video and choose Move to vault.",
                    style = Chitra.type.body, color = Chitra.colors.textMuted, textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(40.dp),
                )
            }
        }
        items(items, key = { it.file.absolutePath }) { item ->
            Row(
                Modifier.fillMaxWidth()
                    .pointerInput(item.file) { detectTapGestures(onTap = { onPlay(item) }, onLongPress = { onLongPress(item) }) }
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val thumb = Modifier.size(width = 136.dp, height = 77.dp).clip(RoundedCornerShape(12.dp))
                if (showPreviews) VaultThumbnail(vault, item, thumb)
                else Box(thumb.background(Chitra.colors.surfaceHigh), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.PlayArrow, null, tint = Chitra.colors.textFaint)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(item.title, style = Chitra.type.body, color = Chitra.colors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text("${item.extension} · ${formatBytes(item.sizeBytes)}", style = Chitra.type.label, color = Chitra.colors.textMuted)
                }
            }
        }
    }
}
