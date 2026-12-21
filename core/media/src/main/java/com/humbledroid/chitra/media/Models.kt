package com.humbledroid.chitra.media

import android.net.Uri

data class VideoFolder(
    val id: Long,            // MediaStore BUCKET_ID
    val name: String,
    val path: String,        // e.g. "Movies/Anime/"
    val videoCount: Int,
    val totalBytes: Long,
    val totalDurationMs: Long,
    val coverVideoId: Long,  // most recent video, used as the folder's cover
    val lastModifiedSec: Long,
)

data class Video(
    val id: Long,
    val uri: Uri,
    val name: String,
    val folderId: Long,
    val durationMs: Long,
    val sizeBytes: Long,
    val width: Int,
    val height: Int,
    val dateModifiedSec: Long,
    /** Folder inside its volume, e.g. "Movies/Anime/" (MediaStore RELATIVE_PATH). */
    val relativePath: String = "",
    /** Storage volume: "primary" for internal storage, else the SD card's id ("1A2B-3C4D"). */
    val volume: String = "primary",
    /** Absolute path. Only readable directly with All files access (or Android 9 and older). */
    val dataPath: String? = null,
) {
    val title: String get() = name.substringBeforeLast('.')
    val extension: String get() = name.substringAfterLast('.', "").uppercase()
    val resolutionLabel: String?
        get() = when (minOf(width, height).takeIf { it > 0 } ?: return null) {
            in 2000..Int.MAX_VALUE -> "4K"
            in 1400..1999 -> "1440p"
            in 1000..1399 -> "1080p"
            in 700..999 -> "720p"
            else -> "SD"
        }
}

data class Library(
    val folders: List<VideoFolder> = emptyList(),
    val videosByFolder: Map<Long, List<Video>> = emptyMap(),
    val loaded: Boolean = false,
)
