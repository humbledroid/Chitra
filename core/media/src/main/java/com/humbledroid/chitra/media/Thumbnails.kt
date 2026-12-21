package com.humbledroid.chitra.media

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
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
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * Thumbnail lookup, cheapest first:
 *  1. memory (LRU)
 *  2. our disk cache (frames we generated earlier)
 *  3. MediaStore's thumbnail (the system already made it; free for MP4/H.264)
 *  4. [fallback]: our own decoder (mpv) for formats the system can't read; saved to disk
 */
object Thumbnails {
    private const val FAILURE_VERSION = 2

    /** Set by the app to plug in a decoder that handles every format. */
    var fallback: (suspend (uri: Uri, out: File) -> Boolean)? = null

    private val memory = object : LruCache<Long, Bitmap>((Runtime.getRuntime().maxMemory() / 16).toInt()) {
        override fun sizeOf(key: Long, value: Bitmap) = value.byteCount
    }

    suspend fun load(context: Context, videoId: Long): Bitmap? {
        memory.get(videoId)?.let { return it }
        return withContext(Dispatchers.IO) {
            val dir = File(context.cacheDir, "thumbs").apply { mkdirs() }
            val disk = File(dir, "$videoId.jpg")
            // Remembered failure, so scrolling doesn't retry forever. Versioned: bumping
            // FAILURE_VERSION (when the decoders improve) retries every earlier failure once.
            val failed = File(dir, "$videoId.none$FAILURE_VERSION")
            if (failed.exists()) return@withContext null
            val uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, videoId)
            val bitmap = decode(disk)
                ?: fromMediaStore(context, videoId, uri)?.takeUnless { it.isBlank() }?.also { save(it, disk) }
                ?: fallback?.let { gen -> if (gen(uri, disk)) decode(disk) else null }
            if (bitmap == null) runCatching { failed.createNewFile() }
            bitmap?.also { memory.put(videoId, it) }
        }
    }

    /** Drop every cached copy (used when a video moves into the vault). */
    fun forget(context: Context, videoId: Long) {
        memory.remove(videoId)
        val dir = File(context.cacheDir, "thumbs")
        File(dir, "$videoId.jpg").delete()
        File(dir, "$videoId.none$FAILURE_VERSION").delete()
    }

    private fun fromMediaStore(context: Context, videoId: Long, uri: Uri): Bitmap? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            context.contentResolver.loadThumbnail(uri, Size(512, 288), null)
        } else {
            @Suppress("DEPRECATION")
            MediaStore.Video.Thumbnails.getThumbnail(
                context.contentResolver, videoId, MediaStore.Video.Thumbnails.MINI_KIND, null,
            )
        }
    }.getOrNull()

    /** The system thumbnailer returns an all-black frame when its decoder fails. */
    private fun Bitmap.isBlank(): Boolean {
        for (y in 1..7) for (x in 1..7) {
            val c = getPixel(width * x / 8, height * y / 8)
            if ((c shr 16 and 0xFF) > 16 || (c shr 8 and 0xFF) > 16 || (c and 0xFF) > 16) return false
        }
        return true
    }

    private fun decode(file: File): Bitmap? =
        if (file.length() > 0) BitmapFactory.decodeFile(file.absolutePath) else null

    private fun save(bitmap: Bitmap, file: File) = runCatching {
        FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.JPEG, 82, it) }
    }
}

@Composable
fun VideoThumbnail(videoId: Long, modifier: Modifier = Modifier, placeholder: Color = Color(0xFF1A1A1F)) {
    val context = LocalContext.current
    val image by produceState<ImageBitmap?>(null, videoId) {
        value = Thumbnails.load(context, videoId)?.asImageBitmap()
    }
    Box(modifier.background(placeholder)) {
        image?.let {
            Image(bitmap = it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
        }
    }
}
