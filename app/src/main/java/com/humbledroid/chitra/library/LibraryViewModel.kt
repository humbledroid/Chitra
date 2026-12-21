package com.humbledroid.chitra.library

import android.app.Application
import android.content.IntentSender
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.humbledroid.chitra.ChitraApp
import com.humbledroid.chitra.media.Library
import com.humbledroid.chitra.media.Progress
import com.humbledroid.chitra.media.Thumbnails
import com.humbledroid.chitra.media.VaultItem
import com.humbledroid.chitra.media.Video
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File

data class ContinueItem(val video: Video, val progress: Progress)

/** A long file operation in progress (moving into / out of the vault). */
data class Busy(val label: String, val progress: Float)

class LibraryViewModel(app: Application) : AndroidViewModel(app) {
    private val chitra = app as ChitraApp
    private val rescan = MutableStateFlow(0)
    val vault = chitra.vault

    @OptIn(ExperimentalCoroutinesApi::class)
    val library: StateFlow<Library> = rescan
        .flatMapLatest { chitra.media.observeLibrary() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Library())

    val progress: StateFlow<Map<String, Progress>> = chitra.database.progress().observeAll()
        .map { list -> list.associateBy { it.uri } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    /** Started but not finished, most recent first. Only videos still in the library. */
    val continueWatching: StateFlow<List<ContinueItem>> = combine(library, progress) { lib, prog ->
        val byUri = lib.videosByFolder.values.flatten().associateBy { it.uri.toString() }
        prog.values
            .filter { !it.isFinished && it.positionSec > 30 }
            .sortedByDescending { it.updatedAt }
            .mapNotNull { p -> byUri[p.uri]?.let { ContinueItem(it, p) } }
            .take(12)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val view: StateFlow<LibraryView> = chitra.libraryPrefs.view
    fun setView(view: LibraryView) = chitra.libraryPrefs.update { view }

    private val _busy = MutableStateFlow<Busy?>(null)
    val busy: StateFlow<Busy?> = _busy.asStateFlow()

    /** One-line message shown briefly at the bottom. */
    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice.asStateFlow()
    fun clearNotice() { _notice.value = null }

    /** Call after the media permission is granted (MediaStore won't notify us). */
    fun rescan() { rescan.value++ }

    // region Vault

    private val _vaultOpen = MutableStateFlow(false)
    val vaultOpen: StateFlow<Boolean> = _vaultOpen.asStateFlow()
    val vaultItems: StateFlow<List<VaultItem>> = vault.items

    fun openVault() {
        _vaultOpen.value = true
        viewModelScope.launch { vault.refresh() }
    }

    /** Called whenever the app leaves the screen: the vault never stays unlocked. */
    fun lockVault() { _vaultOpen.value = false }

    private sealed interface Pending {
        data class VaultMove(val copies: List<Pair<Video, File>>) : Pending
        data class Trash(val count: Int) : Pending
    }
    private var pending: Pending? = null

    /**
     * Copies [videos] into the vault, then asks to delete the originals. Android shows its
     * own confirmation ([confirm]); [onSystemConfirmResult] finishes the move.
     */
    fun moveToVault(videos: List<Video>, confirm: (IntentSender) -> Unit) = viewModelScope.launch {
        val copies = mutableListOf<Pair<Video, File>>()
        for ((index, video) in videos.withIndex()) {
            val label = if (videos.size == 1) "Moving to vault" else "Moving ${index + 1} of ${videos.size}"
            _busy.value = Busy(label, 0f)
            val copy = runCatching { vault.importCopy(video) { _busy.value = Busy(label, it) } }.getOrElse {
                copies.forEach { (_, f) -> vault.discard(f) }
                _busy.value = null
                _notice.value = "Couldn't move: ${it.message ?: "not enough space?"}"
                return@launch
            }
            copies += video to copy
        }
        _busy.value = null
        val sender = runCatching { vault.deleteRequest(videos) }.getOrElse {
            copies.forEach { (_, f) -> vault.discard(f) }
            _notice.value = "Couldn't remove the originals"
            return@launch
        }
        if (sender == null) finishVaultMove(copies, deleted = true)
        else { pending = Pending.VaultMove(copies); confirm(sender) }
    }

    /** Moves [videos] to the system trash (Android 11+) or deletes them (older). */
    fun trash(videos: List<Video>, confirm: (IntentSender) -> Unit) {
        val sender = runCatching { chitra.media.trashRequest(videos) }.getOrElse {
            _notice.value = "Couldn't delete"
            return
        }
        if (sender == null) onTrashed(videos.size, true)
        else { pending = Pending.Trash(videos.size); confirm(sender) }
    }

    /** Result of Android's own confirmation dialog, for whichever request is pending. */
    fun onSystemConfirmResult(ok: Boolean) {
        when (val p = pending) {
            is Pending.VaultMove -> finishVaultMove(p.copies, ok)
            is Pending.Trash -> onTrashed(p.count, ok)
            null -> Unit
        }
        pending = null
    }

    private fun finishVaultMove(copies: List<Pair<Video, File>>, deleted: Boolean) {
        if (deleted) {
            copies.forEach { (video, _) -> Thumbnails.forget(getApplication(), video.id) }
            viewModelScope.launch { vault.refresh() }
            _notice.value = if (copies.size == 1) "Moved to vault" else "Moved ${copies.size} videos to vault"
        } else {
            copies.forEach { (_, f) -> vault.discard(f) }
            _notice.value = "Kept in library"
        }
    }

    private fun onTrashed(count: Int, ok: Boolean) {
        _notice.value = when {
            !ok -> "Nothing deleted"
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> if (count == 1) "Moved to trash" else "Moved $count videos to trash"
            else -> if (count == 1) "Deleted" else "Deleted $count videos"
        }
    }

    fun restore(item: VaultItem) = viewModelScope.launch {
        _busy.value = Busy("Restoring", 0f)
        val ok = vault.restore(item) { _busy.value = Busy("Restoring", it) }
        _busy.value = null
        _notice.value = if (ok) "Restored to Movies/Chitra" else "Couldn't restore"
        vault.refresh()
    }

    fun deleteForever(item: VaultItem) {
        vault.delete(item)
        _notice.value = "Deleted"
    }

    // endregion
}
