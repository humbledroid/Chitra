package com.humbledroid.chitra.player

import android.net.Uri
import android.view.Surface
import kotlinx.coroutines.flow.StateFlow

/**
 * The only playback API the rest of the app sees. Today it is backed by libmpv
 * ([MpvPlayerEngine]); keeping it behind this interface means the engine can be
 * swapped (own LGPL mpv build, or a Media3 fast path) without touching UI code.
 *
 * Battery rule: [state] carries everything that changes rarely (pause, duration,
 * tracks...). Playback position is NOT pushed; the UI pulls it with [positionSec]
 * only while it is actually drawing a scrubber.
 */
interface PlayerEngine {
    val state: StateFlow<PlayerState>

    fun attachSurface(surface: Surface)
    fun detachSurface()
    /** Must be called whenever the surface changes size (rotation, PiP, split screen). */
    fun setSurfaceSize(width: Int, height: Int)

    fun open(uri: Uri, startAtSec: Double = 0.0)
    fun play()
    fun pause()
    fun togglePause()
    /** Unloads the file; the engine stays ready for the next [open]. */
    fun stop()
    /**
     * Off = audio only: mpv stops decoding video entirely (used for background playback,
     * where nobody can see the picture). On again picks up at the current position.
     */
    fun setVideoEnabled(enabled: Boolean)

    /** Current position. Cheap, but call it at UI rate, not per frame. */
    fun positionSec(): Double

    /** Fast seek while the finger is still moving (snaps to keyframes). */
    fun seekPreview(toSec: Double)
    /** Exact seek, used on release. */
    fun seekExact(toSec: Double)
    fun seekRelative(deltaSec: Double)

    fun setSpeed(speed: Double)
    /** Live switch between hardware (MediaCodec) and software (FFmpeg) decoding. */
    fun setHardwareDecoding(enabled: Boolean)
    fun setFitMode(mode: FitMode)
    fun setZoom(zoom: Float)

    fun selectAudioTrack(id: Int)
    /** Pass null to turn subtitles off. */
    fun selectSubtitleTrack(id: Int?)
    /** [select] = show it now; otherwise it's just listed in the subtitle menu. */
    fun addSubtitle(uri: Uri, title: String? = null, select: Boolean = true)
    fun setSubtitleDelay(seconds: Double)

    fun release()
}

data class PlayerState(
    val isLoaded: Boolean = false,
    val isPaused: Boolean = true,
    val isBuffering: Boolean = false,
    val ended: Boolean = false,
    val title: String = "",
    val durationSec: Double = 0.0,
    val speed: Double = 1.0,
    val fitMode: FitMode = FitMode.Fit,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val fps: Double = 0.0,
    /** What mpv is actually using: "mediacodec", "mediacodec-copy", or "no" (software). */
    val hwdecActive: String = "",
    val audioTracks: List<Track> = emptyList(),
    val subtitleTracks: List<Track> = emptyList(),
    val selectedAudioId: Int? = null,
    val selectedSubtitleId: Int? = null,
    val chapters: List<Double> = emptyList(),
    val error: String? = null,
)

val PlayerState.isHardwareDecoding: Boolean
    get() = hwdecActive.isNotEmpty() && hwdecActive != "no"

data class Track(
    val id: Int,
    val title: String?,
    val language: String?,
    val codec: String?,
    val isExternal: Boolean,
) {
    val label: String
        get() = listOfNotNull(title, language?.uppercase()).joinToString(" · ").ifEmpty { "Track $id" }
}

enum class FitMode(val label: String) {
    Fit("Fit"),
    Fill("Fill"),
    Stretch("Stretch"),
    Original("100%");

    fun next(): FitMode = entries[(ordinal + 1) % entries.size]
}

/** The long-press speed ladder. Index 3 (2x) is where a plain hold lands. */
val SpeedSteps = listOf(0.5, 1.0, 1.5, 2.0, 2.5, 3.0, 4.0)
const val HoldSpeedIndex = 3
