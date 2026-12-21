package com.humbledroid.chitra.media

import android.app.RecoverableSecurityException
import android.content.ContentValues
import android.content.Context
import android.content.IntentSender
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream

data class VaultItem(val file: File, val sizeBytes: Long, val addedAt: Long) {
    val name: String get() = file.name
    val title: String get() = file.nameWithoutExtension
    val extension: String get() = file.extension.uppercase()
}

/**
 * Private video vault.
 *
 * Videos are moved into the app's private storage (filesDir/vault). Other apps
 * can't read it, MediaStore doesn't index it, so the videos vanish from the gallery,
 * file managers and Chitra's own library.
 *
 * Trade-offs, on purpose for now:
 *  - Files are not encrypted (encrypting gigabytes costs time and battery; Android
 *    already encrypts app storage at rest). Root access could still read them.
 *  - Uninstalling Chitra deletes the vault. The UI says so; "Restore" moves videos back.
 */
class Vault(context: Context) {
    private val app = context.applicationContext
    private val resolver = app.contentResolver
    val dir: File = File(app.filesDir, "vault").apply { mkdirs() }
    private val thumbDir = File(dir, ".thumbs").apply { mkdirs() }

    private val _items = MutableStateFlow<List<VaultItem>>(emptyList())
    val items: StateFlow<List<VaultItem>> = _items.asStateFlow()

    suspend fun refresh() = withContext(Dispatchers.IO) {
        _items.value = dir.listFiles { f -> f.isFile && !f.name.startsWith(".") }.orEmpty()
            .map { VaultItem(it, it.length(), it.lastModified()) }
            .sortedByDescending { it.addedAt }
    }

    /** Step 1 of a move: copy into the vault. The original is untouched until [deleteRequest]. */
    suspend fun importCopy(video: Video, onProgress: (Float) -> Unit): File = withContext(Dispatchers.IO) {
        val target = uniqueFile(video.name)
        try {
            resolver.openInputStream(video.uri)!!.use { input ->
                FileOutputStream(target).use { output -> copy(input, output, video.sizeBytes, onProgress) }
            }
            target
        } catch (t: Throwable) {
            target.delete()
            throw t
        }
    }

    /**
     * Step 2: delete the originals. Returns an IntentSender when Android needs the user
     * to confirm (Android 10+ asks for files the app didn't create), or null if done.
     */
    fun deleteRequest(videos: List<Video>): IntentSender? = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R ->
            MediaStore.createDeleteRequest(resolver, videos.map { it.uri }).intentSender
        else -> {
            var sender: IntentSender? = null
            for (video in videos) {
                try {
                    resolver.delete(video.uri, null, null)
                } catch (e: SecurityException) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && e is RecoverableSecurityException) {
                        sender = e.userAction.actionIntent.intentSender
                        break // Android 10 confirms one file at a time
                    } else throw e
                }
            }
            sender
        }
    }

    /** Undo step 1 when the user declines deleting the original. */
    fun discard(file: File) {
        file.delete()
    }

    /** Moves a video back to public storage (Movies/Chitra), where every app can see it again. */
    suspend fun restore(item: VaultItem, onProgress: (Float) -> Unit): Boolean = withContext(Dispatchers.IO) {
        val ok = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) restoreViaMediaStore(item, onProgress)
            else restoreLegacy(item, onProgress)
        }.isSuccess
        if (ok) delete(item)
        ok
    }

    private fun restoreViaMediaStore(item: VaultItem, onProgress: (Float) -> Unit) {
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, item.name)
            put(MediaStore.Video.Media.MIME_TYPE, mimeOf(item.file))
            put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/Chitra")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val collection = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = resolver.insert(collection, values) ?: error("insert failed")
        try {
            resolver.openOutputStream(uri)!!.use { out ->
                item.file.inputStream().use { copy(it, out, item.sizeBytes, onProgress) }
            }
            resolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
        } catch (t: Throwable) {
            resolver.delete(uri, null, null)
            throw t
        }
    }

    @Suppress("DEPRECATION")
    private fun restoreLegacy(item: VaultItem, onProgress: (Float) -> Unit) {
        val folder = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "Chitra").apply { mkdirs() }
        val target = File(folder, item.name)
        item.file.inputStream().use { input -> FileOutputStream(target).use { copy(input, it, item.sizeBytes, onProgress) } }
        MediaScannerConnection.scanFile(app, arrayOf(target.absolutePath), null, null)
    }

    /** Permanent: the vault copy is the only copy. */
    fun delete(item: VaultItem) {
        item.file.delete()
        File(thumbDir, "${item.name}.jpg").delete()
        _items.value = _items.value - item
    }

    suspend fun thumbnail(item: VaultItem): Bitmap? = withContext(Dispatchers.IO) {
        val cached = File(thumbDir, "${item.name}.jpg")
        if (cached.length() > 0) return@withContext BitmapFactory.decodeFile(cached.absolutePath)
        val frame = runCatching {
            MediaMetadataRetriever().run {
                try {
                    setDataSource(item.file.absolutePath)
                    val durationUs = (extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0) * 1000
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                        getScaledFrameAtTime(durationUs / 10, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 512, 288)
                    } else {
                        getFrameAtTime(durationUs / 10)
                    }
                } finally { release() }
            }
        }.getOrNull()
        if (frame == null) {
            // Same fallback as the library: mpv decodes what Android can't.
            val made = Thumbnails.fallback?.invoke(Uri.fromFile(item.file), cached) == true
            return@withContext if (made) BitmapFactory.decodeFile(cached.absolutePath) else null
        }
        runCatching { FileOutputStream(cached).use { frame.compress(Bitmap.CompressFormat.JPEG, 82, it) } }
        frame
    }

    private fun uniqueFile(name: String): File {
        var candidate = File(dir, name)
        var n = 1
        while (candidate.exists()) {
            candidate = File(dir, "${name.substringBeforeLast('.')} ($n).${name.substringAfterLast('.', "mp4")}")
            n++
        }
        return candidate
    }

    private fun mimeOf(file: File): String = when (file.extension.lowercase()) {
        "mkv" -> "video/x-matroska"
        else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase()) ?: "video/mp4"
    }

    private fun copy(input: InputStream, output: OutputStream, total: Long, onProgress: (Float) -> Unit) {
        val buffer = ByteArray(1 shl 20)
        var copied = 0L
        var lastReported = -1
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            output.write(buffer, 0, read)
            copied += read
            val percent = if (total > 0) (copied * 100 / total).toInt() else 0
            if (percent != lastReported) { lastReported = percent; onProgress(percent / 100f) }
        }
        output.flush()
    }

    companion object {
        fun uriOf(item: VaultItem): Uri = Uri.fromFile(item.file)
    }
}

@Composable
fun VaultThumbnail(vault: Vault, item: VaultItem, modifier: Modifier = Modifier) {
    val image by produceState<ImageBitmap?>(null, item.file) { value = vault.thumbnail(item)?.asImageBitmap() }
    Box(modifier.background(Color(0xFF1A1A1F))) {
        image?.let { Image(it, null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize()) }
    }
}
