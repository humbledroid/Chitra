package com.humbledroid.chitra.player

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import dev.jdtech.mpv.MPVLib
import dev.jdtech.mpv.MPVLib.MpvEvent
import dev.jdtech.mpv.MPVLib.MpvFormat
import dev.jdtech.mpv.MPVLib.MpvLogLevel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.floor
import kotlin.math.log2

/**
 * libmpv-backed engine.
 *
 * Threading rule: every mpv API call is synchronous and waits for mpv's core, and
 * the core can stall (a hung hardware decoder, a slow network stream). So nothing
 * here ever calls mpv on the caller's thread: all calls are queued onto one
 * dedicated thread, and state flows back through mpv's property observers.
 * The UI thread never blocks on mpv.
 *
 * Decoding path, in order of preference (mpv walks it per file):
 *  1. hwdec=mediacodec      → zero-copy into an AImageReader the GPU samples directly.
 *  2. hwdec=mediacodec-copy → hardware decode, frames copied back (odd drivers).
 *  3. software (FFmpeg)     → anything MediaCodec refuses (Hi10P, VC-1, old codecs).
 *
 * Rendering: spline36 scaling + dithering (cheap, visibly better, no banding on 10-bit);
 * debanding, HDR peak detection and interpolation stay off to save power.
 */
class MpvPlayerEngine(context: Context) : PlayerEngine {

    private val appContext = context.applicationContext
    private val resolver: ContentResolver = appContext.contentResolver

    private val mpvThread = Executors.newSingleThreadExecutor { r -> Thread(r, "chitra-mpv") }
    private val mpv: MPVLib = MPVLib.create(appContext) ?: error("libmpv failed to initialise")

    private val _state = MutableStateFlow(PlayerState())
    override val state: StateFlow<PlayerState> = _state.asStateFlow()

    @Volatile private var released = false
    @Volatile private var surface: Surface? = null
    private var pending: Pair<Uri, Double>? = null // touched only on mpvThread

    /** Runs [block] on the mpv thread. Never blocks the caller. */
    private fun post(block: MPVLib.() -> Unit) {
        if (released) return
        mpvThread.execute {
            if (!released) runCatching { mpv.block() }.onFailure { Log.w(TAG, "mpv call failed", it) }
        }
    }

    // region Position clock
    //
    // mpv reports time-pos as whole seconds (one callback per second instead of one
    // per frame). Between callbacks we extrapolate from the wall clock, so reading
    // the position is free: no JNI, no locks, safe to call every frame.

    @Volatile private var clockPos = 0.0
    @Volatile private var clockAt = 0L
    @Volatile private var lastWholeSecond = -1L
    @Volatile private var pendingSeekTarget: Double? = null

    override fun positionSec(): Double {
        val s = _state.value
        if (s.isPaused || s.isBuffering || !s.isLoaded) return clockPos
        val elapsed = (SystemClock.elapsedRealtime() - clockAt) / 1000.0
        val pos = clockPos + elapsed * s.speed
        return if (s.durationSec > 0) pos.coerceAtMost(s.durationSec) else pos
    }

    private fun setClock(pos: Double) {
        clockPos = pos
        clockAt = SystemClock.elapsedRealtime()
    }

    /** Freeze the extrapolated position before pause/speed changes the slope. */
    private fun rebaseClock() = setClock(positionSec())

    private fun onWholeSecond(value: Long) {
        val seekTarget = pendingSeekTarget
        when {
            // Normal playback crossed a second boundary: the position is exactly `value`.
            value == lastWholeSecond + 1 -> setClock(value.toDouble())
            // A jump (seek): prefer the precise target we asked for.
            seekTarget != null && floor(seekTarget).toLong() == value -> setClock(seekTarget)
            else -> setClock(value.toDouble())
        }
        pendingSeekTarget = null
        lastWholeSecond = value
    }

    // endregion

    // region Setup

    private fun configure() = with(mpv) {
        // Output
        setOptionString("vo", "gpu")
        setOptionString("gpu-context", "android")
        setOptionString("opengl-es", "yes")
        // Quality vs battery: sharp scaling and dithering are cheap on any phone GPU and
        // matter a lot (dithering prevents banding on 10-bit video). Only the expensive
        // extras stay off: debanding, HDR peak detection, interpolation.
        setOptionString("scale", "spline36")
        setOptionString("cscale", "spline36")
        setOptionString("dscale", "mitchell")
        setOptionString("dither-depth", "auto")
        setOptionString("correct-downscaling", "yes")
        setOptionString("sigmoid-upscaling", "yes")
        setOptionString("deband", "no")
        setOptionString("hdr-compute-peak", "no")
        setOptionString("force-window", "no")
        setOptionString("keep-open", "yes")
        setOptionString("idle", "yes")

        // Decoding: zero-copy hardware first, then copy-back, then software.
        // Emulators expose a fake MediaCodec that stalls mpv's decoder, so they get software.
        setOptionString("hwdec", if (isEmulator) "no" else HWDEC_CHAIN)
        setOptionString("hwdec-codecs", "all")

        // Audio
        setOptionString("ao", "audiotrack,opensles")
        setOptionString("audio-pitch-correction", "yes") // natural voices at 2×

        // Sync: audio drives the clock; no interpolation (it forces full-rate GPU work).
        setOptionString("video-sync", "audio")
        setOptionString("interpolation", "no")

        // Cache: read ahead in big chunks so storage can sleep between reads.
        setOptionString("cache", "yes")
        setOptionString("demuxer-max-bytes", "64MiB")
        setOptionString("demuxer-max-back-bytes", "32MiB")

        // Subtitles
        setOptionString("sub-auto", "fuzzy")
        setOptionString("sub-ass-override", "no") // respect styled ASS
        setOptionString("sub-use-margins", "yes")
        setOptionString("sub-scale-with-window", "yes")

        // We draw all UI ourselves.
        setOptionString("osc", "no")
        setOptionString("osd-level", "0")
        setOptionString("input-default-bindings", "no")
        setOptionString("input-vo-keyboard", "no")
        setOptionString("save-position-on-quit", "no")
    }

    private fun observeProperties() = with(mpv) {
        observeProperty("time-pos", MpvFormat.MPV_FORMAT_INT64) // whole seconds only
        observeProperty("pause", MpvFormat.MPV_FORMAT_FLAG)
        observeProperty("paused-for-cache", MpvFormat.MPV_FORMAT_FLAG)
        observeProperty("eof-reached", MpvFormat.MPV_FORMAT_FLAG)
        observeProperty("duration", MpvFormat.MPV_FORMAT_DOUBLE)
        observeProperty("speed", MpvFormat.MPV_FORMAT_DOUBLE)
        observeProperty("container-fps", MpvFormat.MPV_FORMAT_DOUBLE)
        observeProperty("video-params/w", MpvFormat.MPV_FORMAT_INT64)
        observeProperty("video-params/h", MpvFormat.MPV_FORMAT_INT64)
        observeProperty("hwdec-current", MpvFormat.MPV_FORMAT_STRING)
        observeProperty("media-title", MpvFormat.MPV_FORMAT_STRING)
        observeProperty("aid", MpvFormat.MPV_FORMAT_STRING)
        observeProperty("sid", MpvFormat.MPV_FORMAT_STRING)
        observeProperty("track-list", MpvFormat.MPV_FORMAT_NONE)
        observeProperty("chapter-list", MpvFormat.MPV_FORMAT_NONE)
    }

    // endregion

    // region Surface

    override fun attachSurface(surface: Surface) {
        this.surface = surface
        post {
            attachSurface(surface)
            setOptionString("force-window", "yes")
            setPropertyString("vo", "gpu")
            pending?.let { (uri, start) -> pending = null; load(uri, start) }
        }
        applyFrameRate(_state.value.fps)
    }

    override fun detachSurface() {
        surface = null
        if (released) return
        // The Surface dies when surfaceDestroyed() returns, so mpv must let go of it
        // first. Wait for that, but never longer than a moment.
        runCatching {
            mpvThread.submit {
                mpv.setPropertyString("vo", "null")
                mpv.setOptionString("force-window", "no")
                mpv.detachSurface()
            }.get(500, TimeUnit.MILLISECONDS)
        }.onFailure { Log.w(TAG, "detachSurface timed out", it) }
    }

    override fun setSurfaceSize(width: Int, height: Int) = post {
        // Without this mpv keeps rendering for the old size (e.g. portrait) and the
        // compositor stretches it: the picture looks squashed after rotation.
        setPropertyString("android-surface-size", "${width}x$height")
    }

    /**
     * Ask the display for a refresh rate matching the video (e.g. 120 Hz → 48/60 Hz
     * for 24 fps film). A large and often ignored battery win.
     */
    private fun applyFrameRate(fps: Double) {
        val s = surface ?: return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || !s.isValid || fps <= 0) return
        runCatching { s.setFrameRate(fps.toFloat(), Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE) }
    }

    // endregion

    // region Transport

    override fun open(uri: Uri, startAtSec: Double) {
        // Reset only per-file fields. Player-wide ones (pause, speed, fit) keep their value:
        // mpv reports a property only when it changes, so a reset would never be corrected.
        _state.update { PlayerState(isPaused = it.isPaused, speed = it.speed, fitMode = it.fitMode) }
        setClock(startAtSec)
        lastWholeSecond = -1
        pendingSeekTarget = startAtSec.takeIf { it > 1.0 }
        post { if (surface == null) pending = uri to startAtSec else load(uri, startAtSec) }
    }

    /** Runs on the mpv thread. */
    private fun MPVLib.load(uri: Uri, startAtSec: Double) {
        val target = when (uri.scheme) {
            ContentResolver.SCHEME_CONTENT -> openFd(uri) ?: run {
                _state.update { it.copy(error = "Can't open this file") }
                return
            }
            ContentResolver.SCHEME_FILE -> uri.path ?: return
            else -> uri.toString() // http(s), rtsp, … via FFmpeg protocols
        }
        setPropertyString("start", if (startAtSec > 1.0) "$startAtSec" else "none")
        command(arrayOf("loadfile", target, "replace"))
        setPropertyBoolean("pause", false)
    }

    /** mpv can't read content:// URIs, but it can read a raw file descriptor. */
    private fun openFd(uri: Uri): String? = runCatching {
        resolver.openFileDescriptor(uri, "r")?.detachFd()?.let { "fdclose://$it" }
    }.getOrNull()

    override fun play() = post { setPropertyBoolean("pause", false) }
    override fun pause() = post { setPropertyBoolean("pause", true) }
    override fun togglePause() = post { command(arrayOf("cycle", "pause")) }

    override fun stop() {
        post { command(arrayOf("stop")) }
        _state.update { PlayerState(speed = it.speed, fitMode = it.fitMode) }
    }

    override fun setVideoEnabled(enabled: Boolean) = post { setPropertyString("vid", if (enabled) "auto" else "no") }

    // Preview seeks arrive at finger speed; only the latest one matters.
    @Volatile private var previewTarget: Double? = null

    override fun seekPreview(toSec: Double) {
        val alreadyQueued = previewTarget != null
        previewTarget = toSec
        if (!alreadyQueued) post {
            previewTarget?.let { command(arrayOf("seek", "$it", "absolute+keyframes")) }
            previewTarget = null
        }
    }

    override fun seekExact(toSec: Double) {
        previewTarget = null
        pendingSeekTarget = toSec
        setClock(toSec)
        post { command(arrayOf("seek", "$toSec", "absolute+exact")) }
    }

    override fun seekRelative(deltaSec: Double) {
        val target = (positionSec() + deltaSec).coerceAtLeast(0.0)
        val duration = _state.value.durationSec
        seekExact(if (duration > 0) target.coerceAtMost(duration) else target)
    }

    override fun setSpeed(speed: Double) = post { setPropertyDouble("speed", speed) }

    override fun setHardwareDecoding(enabled: Boolean) =
        post { setPropertyString("hwdec", if (enabled) HWDEC_CHAIN else "no") }

    // endregion

    // region Picture

    override fun setFitMode(mode: FitMode) {
        _state.update { it.copy(fitMode = mode) }
        post {
            setPropertyString("keepaspect", if (mode == FitMode.Stretch) "no" else "yes")
            setPropertyDouble("panscan", if (mode == FitMode.Fill) 1.0 else 0.0)
            setPropertyString("video-unscaled", if (mode == FitMode.Original) "yes" else "no")
            setPropertyDouble("video-zoom", 0.0)
        }
    }

    override fun setZoom(zoom: Float) =
        post { setPropertyDouble("video-zoom", log2(zoom.coerceIn(0.25f, 8f).toDouble())) }

    // endregion

    // region Tracks

    override fun selectAudioTrack(id: Int) = post { setPropertyString("aid", "$id") }

    override fun selectSubtitleTrack(id: Int?) = post { setPropertyString("sid", id?.toString() ?: "no") }

    override fun addSubtitle(uri: Uri, title: String?, select: Boolean) = post {
        val target = if (uri.scheme == ContentResolver.SCHEME_CONTENT) openFd(uri) else uri.path
        target ?: return@post
        val flag = if (select) "select" else "auto"
        command(if (title != null) arrayOf("sub-add", target, flag, title) else arrayOf("sub-add", target, flag))
    }

    override fun setSubtitleDelay(seconds: Double) = post { setPropertyDouble("sub-delay", seconds) }

    private fun MPVLib.refreshTracks() {
        val count = getPropertyInt("track-list/count") ?: 0
        val audio = mutableListOf<Track>()
        val subs = mutableListOf<Track>()
        for (i in 0 until count) {
            val type = getPropertyString("track-list/$i/type") ?: continue
            val track = Track(
                id = getPropertyInt("track-list/$i/id") ?: continue,
                title = getPropertyString("track-list/$i/title"),
                language = getPropertyString("track-list/$i/lang"),
                codec = getPropertyString("track-list/$i/codec"),
                isExternal = getPropertyBoolean("track-list/$i/external") ?: false,
            )
            when (type) {
                "audio" -> audio += track
                "sub" -> subs += track
            }
        }
        _state.update { it.copy(audioTracks = audio, subtitleTracks = subs) }
    }

    private fun MPVLib.refreshChapters() {
        val count = getPropertyInt("chapter-list/count") ?: 0
        val chapters = (0 until count).mapNotNull { getPropertyDouble("chapter-list/$it/time") }
        _state.update { it.copy(chapters = chapters) }
    }

    // endregion

    override fun release() {
        if (released) return
        released = true // anything still queued is skipped…
        mpvThread.execute { // …except this, which runs regardless
            runCatching {
                mpv.removeObserver(observer)
                mpv.removeLogObserver(logObserver)
                mpv.destroy()
            }
        }
        mpvThread.shutdown()
    }

    // region mpv callbacks
    //
    // These arrive on mpv's event thread. They only update Kotlin state; any mpv call
    // they need is posted to the mpv thread (calling mpv here can deadlock the core).

    private val observer = object : MPVLib.EventObserver {
        override fun eventProperty(property: String) {
            when (property) {
                "track-list" -> post { refreshTracks() }
                "chapter-list" -> post { refreshChapters() }
            }
        }

        override fun eventProperty(property: String, value: Boolean) {
            when (property) {
                "pause" -> { rebaseClock(); _state.update { it.copy(isPaused = value) } }
                "paused-for-cache" -> { rebaseClock(); _state.update { it.copy(isBuffering = value) } }
                "eof-reached" -> _state.update { it.copy(ended = value) }
            }
        }

        override fun eventProperty(property: String, value: Long) {
            when (property) {
                "time-pos" -> onWholeSecond(value)
                "video-params/w" -> _state.update { it.copy(videoWidth = value.toInt()) }
                "video-params/h" -> _state.update { it.copy(videoHeight = value.toInt()) }
            }
        }

        override fun eventProperty(property: String, value: Double) {
            when (property) {
                "duration" -> _state.update { it.copy(durationSec = value) }
                "speed" -> { rebaseClock(); _state.update { it.copy(speed = value) } }
                "container-fps" -> {
                    _state.update { it.copy(fps = value) }
                    applyFrameRate(value)
                }
            }
        }

        override fun eventProperty(property: String, value: String) {
            when (property) {
                "media-title" -> _state.update { it.copy(title = value) }
                "hwdec-current" -> _state.update { it.copy(hwdecActive = value) }
                "aid" -> _state.update { it.copy(selectedAudioId = value.toIntOrNull()) }
                "sid" -> _state.update { it.copy(selectedSubtitleId = value.toIntOrNull()) }
            }
        }

        override fun event(eventId: Int) {
            when (eventId) {
                MpvEvent.MPV_EVENT_FILE_LOADED -> {
                    post { setPropertyString("start", "none") }
                    rebaseClock()
                    _state.update { it.copy(isLoaded = true, error = null) }
                }
                MpvEvent.MPV_EVENT_PLAYBACK_RESTART -> _state.update { it.copy(isBuffering = false) }
            }
        }

        override fun eventEndFile(reason: Int, error: Int) {
            if (error < 0) _state.update { it.copy(error = "Playback failed ($error)") }
        }
    }

    private val logObserver = object : MPVLib.LogObserver {
        override fun logMessage(prefix: String, level: Int, text: String) {
            val priority = when {
                level <= MpvLogLevel.MPV_LOG_LEVEL_ERROR -> Log.ERROR
                level <= MpvLogLevel.MPV_LOG_LEVEL_WARN -> Log.WARN
                else -> Log.DEBUG
            }
            Log.println(priority, "mpv/$prefix", text.trimEnd())
        }
    }

    // endregion

    // Runs last: the observers above must exist before mpv starts sending events.
    init {
        post {
            configure()
            init()
            addObserver(observer)
            addLogObserver(logObserver)
            requestLogMessages("info")
            observeProperties()
        }
    }

    private companion object {
        const val TAG = "ChitraMpv"
        const val HWDEC_CHAIN = "mediacodec,mediacodec-copy"
        val isEmulator: Boolean = Build.HARDWARE == "ranchu" || Build.HARDWARE == "goldfish" ||
            Build.PRODUCT.startsWith("sdk_gphone") || Build.FINGERPRINT.contains("generic")
    }
}
