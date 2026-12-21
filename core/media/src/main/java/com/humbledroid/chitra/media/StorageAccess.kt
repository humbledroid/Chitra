package com.humbledroid.chitra.media

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File

/** A folder the user granted through the system folder picker (SAF tree). */
data class LinkedFolder(val treeUri: Uri, val documentId: String) {
    /** "primary:Movies/Anime" → "Movies/Anime"; a card's root → "SD card". */
    val label: String
        get() {
            val volume = documentId.substringBefore(':')
            val path = documentId.substringAfter(':', "")
            return when {
                path.isNotEmpty() -> path
                volume == "primary" -> "Internal storage"
                else -> "SD card ($volume)"
            }
        }
}

data class ExternalSubtitle(val uri: Uri, val name: String)

/**
 * How Chitra reaches files beyond MediaStore's video index.
 *
 * Play-friendly path: folders the user links through the system picker (persisted SAF
 * grants). Used to find subtitle files next to a video, which MediaStore never indexes.
 *
 * "full" builds can also hold All files access (MANAGE_EXTERNAL_STORAGE); then videos
 * are opened by real path and mpv finds neighbouring subtitles on its own.
 */
class StorageAccess(context: Context) {
    private val app = context.applicationContext
    private val resolver = app.contentResolver

    private val _folders = MutableStateFlow(readFolders())
    val folders: StateFlow<List<LinkedFolder>> = _folders.asStateFlow()

    private fun readFolders(): List<LinkedFolder> = resolver.persistedUriPermissions
        .filter { it.isReadPermission && DocumentsContract.isTreeUri(it.uri) }
        .map { LinkedFolder(it.uri, DocumentsContract.getTreeDocumentId(it.uri)) }
        .sortedBy { it.label.lowercase() }

    fun link(treeUri: Uri) {
        resolver.takePersistableUriPermission(treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        _folders.value = readFolders()
    }

    fun unlink(folder: LinkedFolder) {
        runCatching { resolver.releasePersistableUriPermission(folder.treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        _folders.value = readFolders()
    }

    /** Can we open arbitrary files by path? (All files access, or legacy storage.) */
    fun hasAllFilesAccess(): Boolean = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> Environment.isExternalStorageManager()
        else -> app.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
    }

    /** A real file path for [video] when the app may read it directly, else null. */
    fun directPath(video: Video): String? =
        video.dataPath?.takeIf { hasAllFilesAccess() && File(it).canRead() }

    /**
     * Subtitle files sitting next to [video] inside any linked folder:
     * "Movie.mkv" matches "Movie.srt", "Movie.en.srt", "Movie.forced.ass", …
     */
    suspend fun findSubtitles(video: Video): List<ExternalSubtitle> = withContext(Dispatchers.IO) {
        if (video.relativePath.isEmpty()) return@withContext emptyList()
        val folderDocId = "${video.volume}:${video.relativePath.trimEnd('/')}"
        val tree = _folders.value.firstOrNull { f ->
            val root = f.documentId
            folderDocId.equals(root, ignoreCase = true) ||
                folderDocId.startsWith(if (root.endsWith(":")) root else "$root/", ignoreCase = true)
        } ?: return@withContext emptyList()

        val base = video.name.substringBeforeLast('.').lowercase()
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree.treeUri, folderDocId)
        val found = mutableListOf<ExternalSubtitle>()
        runCatching {
            resolver.query(
                children,
                arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null, null, null,
            )?.use { c ->
                while (c.moveToNext()) {
                    val name = c.getString(1) ?: continue
                    val lower = name.lowercase()
                    if (lower.substringAfterLast('.') in SUBTITLE_EXTENSIONS && lower.startsWith(base)) {
                        found += ExternalSubtitle(DocumentsContract.buildDocumentUriUsingTree(tree.treeUri, c.getString(0)), name)
                    }
                }
            }
        }
        found.sortedBy { it.name.length } // exact "Movie.srt" before "Movie.fr.srt"
    }

    companion object {
        val SUBTITLE_EXTENSIONS = setOf("srt", "ass", "ssa", "vtt", "sub", "sup", "smi", "ttml")
    }
}
