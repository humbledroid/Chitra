package com.humbledroid.chitra.player

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.media.ImageReader
import android.net.Uri
import android.util.Log
import dev.jdtech.mpv.MPVLib
import dev.jdtech.mpv.MPVLib.MpvEvent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.FileOutputStream

/**
 * Grabs one frame with mpv, for videos the system thumbnailer can't decode
 * (most MKV, HEVC 10-bit, AVI, WMV…).
 *
 * mpv renders into an offscreen ImageReader surface; we read the pixels back and
 * let Android's own JPEG encoder save them. This needs no image encoders in FFmpeg.
 * One file at a time, software decode, and only once per video: the result is
 * cached on disk by the caller.
 */
class MpvThumbnailer(context: Context) {
    private val appContext = context.applicationContext
    private val mutex = Mutex()

    /** Writes a JPEG of a frame ~10% into [uri] to [out]. Returns false on failure. */
    suspend fun capture(uri: Uri, out: File): Boolean = mutex.withLock {
        withContext(Dispatchers.IO) {
            val fd = runCatching {
                appContext.contentResolver.openFileDescriptor(uri, "r")?.detachFd()
            }.getOrNull() ?: return@withContext false

            val mpv = MPVLib.create(appContext) ?: return@withContext false
            val reader = ImageReader.newInstance(WIDTH, HEIGHT, PixelFormat.RGBX_8888, 2)
            val frameReady = CompletableDeferred<Boolean>()
            val observer = object : MPVLib.EventObserver {
                override fun event(eventId: Int) {
                    if (eventId == MpvEvent.MPV_EVENT_PLAYBACK_RESTART) frameReady.complete(true)
                }
                override fun eventEndFile(reason: Int, error: Int) { frameReady.complete(false) }
            }
            try {
                with(mpv) {
                    setOptionString("vo", "gpu")
                    setOptionString("gpu-context", "android")
                    setOptionString("opengl-es", "yes")
                    setOptionString("profile", "fast")
                    setOptionString("hwdec", "no")
                    setOptionString("ao", "null")
                    setOptionString("aid", "no")
                    setOptionString("sid", "no")
                    setOptionString("start", "10%")
                    setOptionString("panscan", "1.0") // fill the 16:9 frame, like the cards
                    setOptionString("keep-open", "yes")
                    setOptionString("idle", "yes")
                    setOptionString("force-window", "yes")
                    setOptionString("config", "no")
                    init()
                    addObserver(observer)
                    attachSurface(reader.surface)
                    setPropertyString("android-surface-size", "${WIDTH}x$HEIGHT")
                    command(arrayOf("loadfile", "fdclose://$fd"))
                }
                val ok = withTimeoutOrNull(10_000) { frameReady.await() } == true
                if (!ok) return@withContext false
                // It plays (muted, offscreen) so frames keep coming; the first buffers can be
                // the cleared window, so take the first frame that isn't black.
                var bitmap: Bitmap? = null
                for (attempt in 0 until 25) {
                    delay(80)
                    val latest = readLatest(reader) ?: continue
                    bitmap?.recycle()
                    bitmap = latest
                    if (!latest.isBlank()) break
                }
                // TODO: on the Android emulator mpv presents only the cleared (black) buffer to
                //  the ImageReader. Verify on a real device; if it persists, switch to mpv's
                //  render API (mpv_render_context + an EGL pbuffer) and glReadPixels.
                if (bitmap == null || bitmap.isBlank()) return@withContext false
                FileOutputStream(out).use { bitmap.compress(Bitmap.CompressFormat.JPEG, 82, it) }
                bitmap.recycle()
                true
            } catch (t: Throwable) {
                Log.w(TAG, "capture failed for $uri", t)
                false
            } finally {
                runCatching {
                    mpv.removeObserver(observer)
                    mpv.setPropertyString("vo", "null")
                    mpv.detachSurface()
                    mpv.destroy()
                }
                reader.close()
            }
        }
    }

    private fun readLatest(reader: ImageReader): Bitmap? {
        val image = reader.acquireLatestImage() ?: return null
        return image.use {
            val plane = it.planes[0]
            val rowPixels = plane.rowStride / plane.pixelStride
            val padded = Bitmap.createBitmap(rowPixels, HEIGHT, Bitmap.Config.ARGB_8888)
            padded.copyPixelsFromBuffer(plane.buffer)
            if (rowPixels == WIDTH) padded
            else Bitmap.createBitmap(padded, 0, 0, WIDTH, HEIGHT).also { padded.recycle() }
        }
    }

    /** True when a sparse grid of samples is all near-black. */
    private fun Bitmap.isBlank(): Boolean {
        for (y in 1..7) for (x in 1..7) {
            val c = getPixel(width * x / 8, height * y / 8)
            if ((c shr 16 and 0xFF) > 16 || (c shr 8 and 0xFF) > 16 || (c and 0xFF) > 16) return false
        }
        return true
    }

    private companion object {
        const val TAG = "ChitraThumb"
        const val WIDTH = 512
        const val HEIGHT = 288
    }
}
