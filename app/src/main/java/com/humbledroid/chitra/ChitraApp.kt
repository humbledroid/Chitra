package com.humbledroid.chitra

import android.app.Application
import com.humbledroid.chitra.media.ChitraDatabase
import com.humbledroid.chitra.media.MediaRepository
import com.humbledroid.chitra.media.Thumbnails
import com.humbledroid.chitra.media.Vault
import com.humbledroid.chitra.media.StorageAccess
import com.humbledroid.chitra.library.LibraryPrefs
import com.humbledroid.chitra.player.MpvThumbnailer
import com.humbledroid.chitra.player.MpvPlayerEngine
import com.humbledroid.chitra.playback.PlaybackSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Hand-rolled DI: three singletons don't justify Hilt yet. */
class ChitraApp : Application() {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val media by lazy { MediaRepository(this) }
    val database by lazy { ChitraDatabase.get(this) }
    val vault by lazy { Vault(this) }
    val storage by lazy { StorageAccess(this) }
    /** The one player engine and its session; app-scoped so playback can outlive the screen. */
    val playback by lazy { PlaybackSession(this, MpvPlayerEngine(this), appScope) }
    val libraryPrefs by lazy { LibraryPrefs(this) }

    override fun onCreate() {
        super.onCreate()
        // MediaStore can't thumbnail most MKV/HEVC/AVI files; mpv can.
        val thumbnailer = MpvThumbnailer(this)
        Thumbnails.fallback = thumbnailer::capture
    }
}
