package com.humbledroid.chitra.designsystem

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/**
 * Chitra's look: near-black, quiet, content first. One warm accent used sparingly
 * (progress, active states). No tinted Material surfaces, no elevation shadows.
 */
@Immutable
data class ChitraColors(
    val background: Color = Color(0xFF0A0A0C),
    val surface: Color = Color(0xFF141417),
    val surfaceHigh: Color = Color(0xFF1E1E23),
    val outline: Color = Color(0x14FFFFFF),
    val text: Color = Color(0xFFF4F2EE),
    val textMuted: Color = Color(0xFF9A9AA3),
    val textFaint: Color = Color(0xFF5E5E66),
    val accent: Color = Color(0xFFFF6A3D),
    val scrim: Color = Color(0x99000000),
    val glass: Color = Color(0x59101014),
)

@Immutable
data class ChitraType(
    val display: TextStyle = TextStyle(fontSize = 34.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.03).em),
    val title: TextStyle = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.01).em),
    val body: TextStyle = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Medium),
    val label: TextStyle = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium),
    val caption: TextStyle = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.04.em),
    val mono: TextStyle = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
)

val LocalChitraColors = staticCompositionLocalOf { ChitraColors() }
val LocalChitraType = staticCompositionLocalOf { ChitraType() }

object Chitra {
    val colors: ChitraColors @Composable get() = LocalChitraColors.current
    val type: ChitraType @Composable get() = LocalChitraType.current
}

@Composable
fun ChitraTheme(content: @Composable () -> Unit) {
    val c = ChitraColors()
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = c.accent, background = c.background, surface = c.surface,
            onBackground = c.text, onSurface = c.text,
        ),
    ) {
        androidx.compose.runtime.CompositionLocalProvider(
            LocalChitraColors provides c,
            LocalChitraType provides ChitraType(),
            content = content,
        )
    }
}
