package com.humbledroid.chitra.library

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class LibraryLayout(val label: String) { Cards("Cards"), Grid("Grid"), Compact("Compact"), List("List") }

data class LibraryView(
    val layout: LibraryLayout = LibraryLayout.Cards,
    /** Off = folder/play glyphs instead of video frames, everywhere in the library. */
    val showPreviews: Boolean = true,
)

/** Two small values: SharedPreferences is plenty. */
class LibraryPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("library", Context.MODE_PRIVATE)
    private val _view = MutableStateFlow(read())
    val view: StateFlow<LibraryView> = _view.asStateFlow()

    private fun read() = LibraryView(
        layout = runCatching { LibraryLayout.valueOf(prefs.getString("layout", null)!!) }.getOrDefault(LibraryLayout.Cards),
        showPreviews = prefs.getBoolean("previews", true),
    )

    fun update(transform: (LibraryView) -> LibraryView) {
        val next = transform(_view.value)
        prefs.edit().putString("layout", next.layout.name).putBoolean("previews", next.showPreviews).apply()
        _view.value = next
    }
}
