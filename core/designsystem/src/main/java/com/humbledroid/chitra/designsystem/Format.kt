package com.humbledroid.chitra.designsystem

import java.util.Locale
import kotlin.math.abs

fun formatTime(seconds: Double): String {
    val total = abs(seconds).toLong()
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    else String.format(Locale.US, "%d:%02d", m, s)
}

fun formatDelta(seconds: Double): String = (if (seconds < 0) "−" else "+") + formatTime(seconds)

fun formatBytes(bytes: Long): String = when {
    bytes >= 1L shl 30 -> String.format(Locale.US, "%.1f GB", bytes / (1L shl 30).toDouble())
    bytes >= 1L shl 20 -> String.format(Locale.US, "%.0f MB", bytes / (1L shl 20).toDouble())
    else -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
}

fun formatSpeed(speed: Double): String =
    if (speed % 1.0 == 0.0) "${speed.toInt()}×" else "${speed}×"
