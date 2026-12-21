package com.humbledroid.chitra.media

import android.content.ContentUris
import android.content.Context
import android.content.IntentSender
import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.MediaStore.Video.Media
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import java.io.File

/**
 * Reads the device's videos from MediaStore and groups them by folder.
 * No MANAGE_EXTERNAL_STORAGE and no filesystem walk: MediaStore already indexes
 * everything, and querying it costs a few milliseconds.
 */
class MediaRepository(context: Context) {

    private val resolver = context.applicationContext.contentResolver
    private val collection =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        else Media.EXTERNAL_CONTENT_URI

    /** Emits a fresh scan now and whenever MediaStore changes (debounced). */
    @OptIn(FlowPreview::class)
    fun observeLibrary(): Flow<Library> = mediaStoreChanges()
        .onStart { emit(Unit) }
        .debounce(300)
        .conflate()
        .map { scan() }
        .flowOn(Dispatchers.IO)

    private fun scan(): Library {
        val folderNames = HashMap<Long, String>()
        val folderPaths = HashMap<Long, String>()
        val videos = queryVideos(folderNames, folderPaths)
        val folders = videos
            .groupBy { it.folderId }
            .map { (id, items) ->
                val newest = items.maxBy { it.dateModifiedSec }
                VideoFolder(
                    id = id,
                    name = folderNames[id] ?: "Unknown",
                    path = folderPaths[id] ?: "",
                    videoCount = items.size,
                    totalBytes = items.sumOf { it.sizeBytes },
                    totalDurationMs = items.sumOf { it.durationMs },
                    coverVideoId = newest.id,
                    lastModifiedSec = newest.dateModifiedSec,
                )
            }
            .sortedByDescending { it.lastModifiedSec }
        return Library(folders, videos.groupBy { it.folderId }, loaded = true)
    }

    private fun queryVideos(
        folderNames: MutableMap<Long, String>,
        folderPaths: MutableMap<Long, String>,
    ): List<Video> {
        val q = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
        val projection = buildList {
            add(Media._ID); add(Media.DISPLAY_NAME); add(Media.DURATION); add(Media.SIZE)
            add(Media.WIDTH); add(Media.HEIGHT); add(Media.DATE_MODIFIED)
            add(Media.BUCKET_ID); add(Media.BUCKET_DISPLAY_NAME)
            @Suppress("DEPRECATION") add(Media.DATA)
            if (q) { add(Media.RELATIVE_PATH); add(Media.VOLUME_NAME) }
        }.toTypedArray()

        val out = ArrayList<Video>()
        resolver.query(collection, projection, null, null, "${Media.DATE_MODIFIED} DESC")?.use { c ->
            val idCol = c.getColumnIndexOrThrow(Media._ID)
            val nameCol = c.getColumnIndexOrThrow(Media.DISPLAY_NAME)
            val durCol = c.getColumnIndexOrThrow(Media.DURATION)
            val sizeCol = c.getColumnIndexOrThrow(Media.SIZE)
            val wCol = c.getColumnIndexOrThrow(Media.WIDTH)
            val hCol = c.getColumnIndexOrThrow(Media.HEIGHT)
            val dateCol = c.getColumnIndexOrThrow(Media.DATE_MODIFIED)
            val bucketCol = c.getColumnIndexOrThrow(Media.BUCKET_ID)
            val bucketNameCol = c.getColumnIndexOrThrow(Media.BUCKET_DISPLAY_NAME)
            @Suppress("DEPRECATION") val dataCol = c.getColumnIndexOrThrow(Media.DATA)
            val relCol = if (q) c.getColumnIndexOrThrow(Media.RELATIVE_PATH) else -1
            val volCol = if (q) c.getColumnIndexOrThrow(Media.VOLUME_NAME) else -1
            while (c.moveToNext()) {
                val id = c.getLong(idCol)
                val bucket = c.getLong(bucketCol)
                if (bucket !in folderNames) {
                    folderNames[bucket] = c.getString(bucketNameCol) ?: "Internal storage"
                    folderPaths[bucket] = if (q) c.getString(relCol).orEmpty() else File(c.getString(dataCol).orEmpty()).parent.orEmpty()
                }
                out += Video(
                    id = id,
                    uri = ContentUris.withAppendedId(collection, id),
                    name = c.getString(nameCol) ?: "Video",
                    folderId = bucket,
                    durationMs = c.getLong(durCol),
                    sizeBytes = c.getLong(sizeCol),
                    width = c.getInt(wCol),
                    height = c.getInt(hCol),
                    dateModifiedSec = c.getLong(dateCol),
                    relativePath = if (q) c.getString(relCol).orEmpty() else "",
                    volume = if (q) volumeId(c.getString(volCol)) else "primary",
                    dataPath = c.getString(dataCol),
                )
            }
        }
        return out
    }

    /**
     * Removes videos. Android 11+: moves them to the system trash (restorable for 30 days
     * from the Gallery/Files app) behind one system confirmation for the whole batch.
     * Returns that confirmation, or null when the delete already happened (Android 9 and older).
     */
    fun trashRequest(videos: List<Video>): IntentSender? = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R ->
            MediaStore.createTrashRequest(resolver, videos.map { it.uri }, true).intentSender
        else -> {
            var sender: IntentSender? = null
            for (video in videos) {
                try {
                    resolver.delete(video.uri, null, null)
                } catch (e: SecurityException) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && e is android.app.RecoverableSecurityException) {
                        sender = e.userAction.actionIntent.intentSender
                        break
                    } else throw e
                }
            }
            sender
        }
    }

    /** MediaStore says "external_primary" / "1a2b-3c4d"; SAF document ids use "primary" / "1A2B-3C4D". */
    private fun volumeId(volumeName: String?): String = when (volumeName) {
        null, MediaStore.VOLUME_EXTERNAL_PRIMARY, MediaStore.VOLUME_EXTERNAL -> "primary"
        else -> volumeName.uppercase()
    }

    private fun mediaStoreChanges(): Flow<Unit> = callbackFlow {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { trySend(Unit) }
        }
        resolver.registerContentObserver(collection, true, observer)
        awaitClose { resolver.unregisterContentObserver(observer) }
    }
}
