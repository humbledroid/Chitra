package com.humbledroid.chitra.player

import android.app.Application
import android.net.Uri
import java.io.File
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.humbledroid.chitra.ChitraApp
import com.humbledroid.chitra.media.Progress
import com.humbledroid.chitra.media.Video
import com.humbledroid.chitra.playback.NowPlaying
import com.humbledroid.chitra.playback.OrientationMode
import com.humbledroid.chitra.playback.PlaybackService
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Owns the engine so rotation, PiP and config changes never restart decoding. */
class PlayerViewModel(app: Application) : AndroidViewModel(app) {
    private val chitra = app as ChitraApp
    private val progressDao = chitra.database.progress()

    private val playback = chitra.playback
    val engine: PlayerEngine = playback.engine
    val state: StateFlow<PlayerState> = engine.state
    val nowPlaying: StateFlow<NowPlaying?> = playback.nowPlaying
    val backgroundPlay: StateFlow<Boolean> = playback.backgroundPlay
    fun setBackgroundPlay(enabled: Boolean) = playback.setBackgroundPlay(enabled)
    val orientation: StateFlow<OrientationMode> = playback.orientation
    fun setOrientation(mode: OrientationMode) = playback.setOrientation(mode)

    /** The other videos in the same folder: this is the "Up next" queue. */
    private val _playlist = MutableStateFlow<List<Video>>(emptyList())
    val playlist: StateFlow<List<Video>> = _playlist.asStateFlow()

    /** Hardware volume key presses (+1 / -1), handled by the player UI instead of the system. */
    private val _volumeKeys = MutableSharedFlow<Int>(extraBufferCapacity = 16)
    val volumeKeys: SharedFlow<Int> = _volumeKeys
    fun onVolumeKey(direction: Int) { _volumeKeys.tryEmit(direction) }

    init {
        // Auto-advance to the next video in the folder.
        viewModelScope.launch {
            state.map { it.ended }.distinctUntilChanged().filter { it }.collect {
                saveProgress()
                next()
            }
        }
    }

    fun open(item: NowPlaying) {
        if (nowPlaying.value?.uri == item.uri && state.value.isLoaded) return
        saveProgress()
        playback.setNowPlaying(item)
        viewModelScope.launch {
            val saved = progressDao.get(item.uri.toString())
            val start = saved?.takeUnless { it.isFinished }?.positionSec ?: 0.0
            val library = if (item.videoId != null || item.folderId != null) chitra.media.observeLibrary().first() else null
            val video = item.videoId?.let { id -> library?.videosByFolder?.values?.firstNotNullOfOrNull { list -> list.find { it.id == id } } }

            // With All files access, open the real file: mpv then finds subtitles beside it itself.
            val direct = video?.let { chitra.storage.directPath(it) }
            engine.open(direct?.let { Uri.fromFile(File(it)) } ?: item.uri, start)

            // Otherwise look for them in folders the user linked.
            if (direct == null && video != null) {
                val subs = chitra.storage.findSubtitles(video)
                if (subs.isNotEmpty()) {
                    state.first { it.isLoaded }
                    val selectFirst = state.value.selectedSubtitleId == null
                    subs.forEachIndexed { i, sub -> engine.addSubtitle(sub.uri, sub.name, select = selectFirst && i == 0) }
                }
            }

            val folderId = item.folderId
            if (folderId != null && _playlist.value.none { it.folderId == folderId }) {
                // Natural order (Episode 2 before Episode 10) for the queue.
                _playlist.value = library?.videosByFolder?.get(folderId).orEmpty().sortedWith(compareBy(NaturalOrder) { it.name })
            }
        }
    }

    private fun neighbour(offset: Int): Video? {
        val list = _playlist.value
        val index = list.indexOfFirst { it.uri == nowPlaying.value?.uri }
        return if (index < 0) null else list.getOrNull(index + offset)
    }

    fun hasNext() = neighbour(+1) != null
    fun hasPrevious() = neighbour(-1) != null
    fun next() { neighbour(+1)?.let { open(it.toNowPlaying()) } }
    fun previous() { neighbour(-1)?.let { open(it.toNowPlaying()) } }

    fun saveProgress() {
        val item = nowPlaying.value ?: return
        val duration = state.value.durationSec
        if (duration <= 0) return
        val position = engine.positionSec()
        chitra.appScope.launch {
            progressDao.save(Progress(item.uri.toString(), item.title, item.videoId, position, duration))
        }
    }

    override fun onCleared() {
        saveProgress()
        // The engine is app-scoped. Only stop it if nothing is playing in the background.
        if (!PlaybackService.running) {
            engine.stop()
            playback.setNowPlaying(null)
            playback.release()
        }
    }
}

fun Video.toNowPlaying() = NowPlaying(uri, title, id, folderId)

/** "ep2" < "ep10". */
private object NaturalOrder : Comparator<String> {
    private val chunk = Regex("\\d+|\\D+")
    override fun compare(a: String, b: String): Int {
        val x = chunk.findAll(a.lowercase()).map { it.value }.toList()
        val y = chunk.findAll(b.lowercase()).map { it.value }.toList()
        for (i in 0 until minOf(x.size, y.size)) {
            val p = x[i]; val q = y[i]
            val c = if (p[0].isDigit() && q[0].isDigit()) {
                p.trimStart('0').length.compareTo(q.trimStart('0').length).takeIf { it != 0 } ?: p.compareTo(q)
            } else p.compareTo(q)
            if (c != 0) return c
        }
        return x.size.compareTo(y.size)
    }
}
