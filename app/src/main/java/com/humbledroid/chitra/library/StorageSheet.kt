package com.humbledroid.chitra.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.humbledroid.chitra.BuildConfig
import com.humbledroid.chitra.designsystem.Chitra
import com.humbledroid.chitra.designsystem.ChitraSheet
import com.humbledroid.chitra.designsystem.SettingRow
import com.humbledroid.chitra.designsystem.SheetAction
import com.humbledroid.chitra.designsystem.SheetTitle
import com.humbledroid.chitra.media.LinkedFolder

@Composable
fun StorageSheet(
    folders: List<LinkedFolder>,
    allFilesGranted: Boolean,
    onLinkFolder: () -> Unit,
    onUnlink: (LinkedFolder) -> Unit,
    onAllFilesSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    ChitraSheet(onDismiss) {
        SheetTitle(
            "Storage access",
            "Videos are found through Android's media index. Linking a folder also lets Chitra load subtitle files saved next to your videos.",
        )
        if (BuildConfig.ALL_FILES_ACCESS) {
            SettingRow(
                label = "All files access",
                description = "Open files directly. Subtitles beside any video load automatically, no linking needed.",
                checked = allFilesGranted,
                onToggle = onAllFilesSettings,
            )
        }
        Text("LINKED FOLDERS", style = Chitra.type.caption, color = Chitra.colors.textMuted, modifier = Modifier.padding(top = 8.dp))
        if (folders.isEmpty()) {
            Text("None yet", style = Chitra.type.label, color = Chitra.colors.textFaint, modifier = Modifier.padding(vertical = 6.dp))
        }
        folders.forEach { folder ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Icon(Icons.Rounded.Folder, null, tint = Chitra.colors.textMuted, modifier = Modifier.size(22.dp))
                Text(folder.label, style = Chitra.type.body, color = Chitra.colors.text, modifier = Modifier.weight(1f))
                Icon(
                    Icons.Rounded.Close, "Unlink", tint = Chitra.colors.textMuted,
                    modifier = Modifier.size(22.dp).clickable { onUnlink(folder) },
                )
            }
        }
        SheetAction(Icons.Rounded.CreateNewFolder, "Link a folder") { onLinkFolder() }
        Spacer(Modifier.height(8.dp))
    }
}
