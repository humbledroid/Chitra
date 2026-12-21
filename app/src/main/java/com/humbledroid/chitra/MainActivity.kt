package com.humbledroid.chitra

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.humbledroid.chitra.designsystem.Chitra
import com.humbledroid.chitra.designsystem.ChitraSheet
import com.humbledroid.chitra.designsystem.ChitraTheme
import com.humbledroid.chitra.designsystem.GlassPill
import com.humbledroid.chitra.designsystem.SheetAction
import com.humbledroid.chitra.designsystem.SheetTitle
import com.humbledroid.chitra.library.FolderScreen
import com.humbledroid.chitra.library.LibraryScreen
import com.humbledroid.chitra.library.LibraryViewModel
import com.humbledroid.chitra.library.StorageSheet
import com.humbledroid.chitra.library.ViewOptionsSheet
import com.humbledroid.chitra.media.VaultItem
import com.humbledroid.chitra.media.Video
import com.humbledroid.chitra.player.PlayerActivity
import com.humbledroid.chitra.vault.VaultLock
import com.humbledroid.chitra.vault.VaultScreen
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {

    private val vm: LibraryViewModel by viewModels()

    private val mediaPermissions: Array<String> = when {
        Build.VERSION.SDK_INT >= 34 -> arrayOf(
            Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
        )
        Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_VIDEO)
        Build.VERSION.SDK_INT >= 29 -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE)
    }

    private fun hasMediaAccess() = mediaPermissions.any {
        ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            ChitraTheme {
                var granted by rememberSaveable { mutableStateOf(hasMediaAccess()) }
                val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
                    granted = hasMediaAccess()
                    if (granted) vm.rescan()
                }
                if (granted) Home() else PermissionScreen { launcher.launch(mediaPermissions) }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        vm.lockVault() // leaving the app always locks the vault
    }

    @Composable
    private fun Home() {
        val library by vm.library.collectAsStateWithLifecycle()
        val progress by vm.progress.collectAsStateWithLifecycle()
        val continueWatching by vm.continueWatching.collectAsStateWithLifecycle()
        val view by vm.view.collectAsStateWithLifecycle()
        val vaultOpen by vm.vaultOpen.collectAsStateWithLifecycle()
        val vaultItems by vm.vaultItems.collectAsStateWithLifecycle()
        val busy by vm.busy.collectAsStateWithLifecycle()
        val notice by vm.notice.collectAsStateWithLifecycle()

        var openFolderId by rememberSaveable { mutableStateOf<Long?>(null) }
        var showViewSheet by remember { mutableStateOf(false) }
        var showStorageSheet by remember { mutableStateOf(false) }
        val linkedFolders by chitra.storage.folders.collectAsStateWithLifecycle()
        val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) runCatching { chitra.storage.link(uri) }.onFailure { showNotice("Couldn't link that folder") }
        }
        var selected by remember { mutableStateOf<Set<Long>>(emptySet()) }
        LaunchedEffect(openFolderId) { selected = emptySet() } // selection belongs to one folder
        var vaultActions by remember { mutableStateOf<VaultItem?>(null) }
        var confirmDelete by remember { mutableStateOf<VaultItem?>(null) }
        val openFolder = library.folders.firstOrNull { it.id == openFolderId }

        val deleteLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
            vm.onSystemConfirmResult(it.resultCode == Activity.RESULT_OK)
        }
        val credentialLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            if (it.resultCode == Activity.RESULT_OK) vm.openVault()
        }
        fun unlockVault() {
            if (!VaultLock.isAvailable(this)) {
                showNotice("Set a screen lock in Settings to use the vault")
                return
            }
            runCatching {
                VaultLock.authenticate(this, legacyLauncher = { credentialLauncher.launch(it) }) { ok -> if (ok) vm.openVault() }
            }.onFailure { showNotice("Couldn't show the unlock prompt") }
        }

        // No screenshots, screen recording or recents preview while the vault is open.
        LaunchedEffect(vaultOpen) {
            if (vaultOpen) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        LaunchedEffect(notice) { if (notice != null) { delay(2_500); vm.clearNotice() } }
        LaunchedEffect(Unit) { vm.rescan() }

        BackHandler(enabled = vaultOpen) { vm.lockVault() }
        BackHandler(enabled = !vaultOpen && openFolderId != null) {
            if (selected.isNotEmpty()) selected = emptySet() else openFolderId = null
        }

        Box(Modifier.fillMaxSize()) {
            val screen: Any = when {
                vaultOpen -> "vault"
                openFolder != null -> openFolder
                else -> "library"
            }
            AnimatedContent(targetState = screen, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "nav") { target ->
                when (target) {
                    "vault" -> VaultScreen(
                        vault = vm.vault,
                        items = vaultItems,
                        showPreviews = view.showPreviews,
                        onBack = vm::lockVault,
                        onPlay = { startActivity(PlayerActivity.vaultIntent(this@MainActivity, it)) },
                        onLongPress = { vaultActions = it },
                    )
                    "library" -> LibraryScreen(
                        library = library,
                        view = view,
                        continueWatching = continueWatching,
                        onOpenFolder = { openFolderId = it.id },
                        onPlay = { startActivity(PlayerActivity.intent(this@MainActivity, it)) },
                        onOpenViewOptions = { showViewSheet = true },
                        onSecretGesture = ::unlockVault,
                    )
                    else -> {
                        val folder = openFolder ?: return@AnimatedContent
                        val videos = library.videosByFolder[folder.id].orEmpty()
                        fun chosen() = videos.filter { it.id in selected }
                        val confirm: (android.content.IntentSender) -> Unit =
                            { sender -> deleteLauncher.launch(IntentSenderRequest.Builder(sender).build()) }
                        FolderScreen(
                            folder = folder,
                            videos = videos,
                            progress = progress,
                            showPreviews = view.showPreviews,
                            selected = selected,
                            onBack = { openFolderId = null },
                            onPlay = { startActivity(PlayerActivity.intent(this@MainActivity, it)) },
                            onToggleSelect = { v -> selected = if (v.id in selected) selected - v.id else selected + v.id },
                            onSelectAll = { selected = videos.map { it.id }.toSet() },
                            onClearSelection = { selected = emptySet() },
                            onVaultSelected = { vm.moveToVault(chosen(), confirm); selected = emptySet() },
                            onDeleteSelected = { vm.trash(chosen(), confirm); selected = emptySet() },
                        )
                    }
                }
            }

            if (showViewSheet) ViewOptionsSheet(
                view, vm::setView,
                onOpenStorage = { showViewSheet = false; showStorageSheet = true },
            ) { showViewSheet = false }

            if (showStorageSheet) StorageSheet(
                folders = linkedFolders,
                allFilesGranted = allFilesGranted,
                onLinkFolder = { folderPicker.launch(null) },
                onUnlink = { chitra.storage.unlink(it) },
                onAllFilesSettings = ::openAllFilesSettings,
            ) { showStorageSheet = false }

            vaultActions?.let { item ->
                ChitraSheet(onDismiss = { vaultActions = null }) {
                    SheetTitle(item.title)
                    SheetAction(Icons.Rounded.LockOpen, "Restore to gallery") { vaultActions = null; vm.restore(item) }
                    SheetAction(Icons.Rounded.DeleteForever, "Delete permanently", destructive = true) {
                        vaultActions = null
                        confirmDelete = item
                    }
                }
            }

            confirmDelete?.let { item ->
                ChitraSheet(onDismiss = { confirmDelete = null }) {
                    SheetTitle("Delete “${item.title}”?", "The vault holds the only copy. This can't be undone.")
                    SheetAction(Icons.Rounded.DeleteForever, "Delete permanently", destructive = true) {
                        confirmDelete = null
                        vm.deleteForever(item)
                    }
                }
            }

            busy?.let { b ->
                Box(Modifier.fillMaxSize().background(Color(0x99000000)).clickable(enabled = false) {}, contentAlignment = Alignment.Center) {
                    GlassPill {
                        Text("${b.label} · ${(b.progress * 100).roundToInt()}%", style = Chitra.type.body, color = Chitra.colors.text)
                    }
                }
            }

            AnimatedVisibility(
                visible = notice != null || localNotice != null,
                enter = fadeIn(), exit = fadeOut(),
                modifier = Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.navigationBars).padding(bottom = 24.dp),
            ) {
                GlassPill { Text(notice ?: localNotice.orEmpty(), style = Chitra.type.label, color = Chitra.colors.text) }
            }
            LaunchedEffect(localNotice) { if (localNotice != null) { delay(2_500); localNotice = null } }
        }
    }

    private val chitra get() = application as ChitraApp

    /** Re-read on every resume: the user grants All files access in system Settings. */
    private var allFilesGranted by mutableStateOf(false)

    override fun onResume() {
        super.onResume()
        allFilesGranted = chitra.storage.hasAllFilesAccess()
    }

    private fun openAllFilesSettings() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName"))
        runCatching { startActivity(intent) }.onFailure { startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
    }

    private var localNotice by mutableStateOf<String?>(null)
    private fun showNotice(text: String) { localNotice = text }
}

@Composable
private fun PermissionScreen(onGrant: () -> Unit) {
    Column(
        Modifier.fillMaxSize().background(Chitra.colors.background).padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Rounded.VideoLibrary, null, tint = Chitra.colors.accent, modifier = Modifier.size(56.dp))
        Text("Your videos, by folder", style = Chitra.type.title, color = Chitra.colors.text)
        Text(
            "Chitra needs access to the videos on this device. Nothing leaves your phone.",
            style = Chitra.type.label, color = Chitra.colors.textMuted, textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            "Allow access",
            style = Chitra.type.body,
            color = Color.Black,
            modifier = Modifier
                .clip(CircleShape)
                .background(Chitra.colors.text)
                .clickable(onClick = onGrant)
                .padding(horizontal = 28.dp, vertical = 14.dp),
        )
    }
}
