package com.dorlo.pdfmarkuppro.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val BrandRed = Color(0xFFDC2F3C)
val BrandRedDark = Color(0xFFB21022)

private val Light = lightColorScheme(
    primary = BrandRed, onPrimary = Color.White,
    primaryContainer = Color(0xFFFFDADB), onPrimaryContainer = Color(0xFF40000A),
    secondary = Color(0xFF5B5F66), onSecondary = Color.White,
    secondaryContainer = Color(0xFFE6E8EC), onSecondaryContainer = Color(0xFF1B1D21),
    tertiary = Color(0xFF2563EB),
    background = Color(0xFFF7F7F8), onBackground = Color(0xFF1B1B1F),
    surface = Color.White, onSurface = Color(0xFF1B1B1F),
    surfaceVariant = Color(0xFFEFEFF2), onSurfaceVariant = Color(0xFF55575E),
    surfaceContainer = Color(0xFFF2F2F4), surfaceContainerHigh = Color(0xFFECECEF), surfaceContainerLow = Color(0xFFF8F8F9),
    surfaceContainerHighest = Color(0xFFE6E6E9), surfaceContainerLowest = Color.White,
    outline = Color(0xFFBDBEC4), outlineVariant = Color(0xFFDFE0E4),
)

private val Dark = darkColorScheme(
    primary = Color(0xFFFF6B74), onPrimary = Color(0xFF4A0010),
    primaryContainer = Color(0xFF8E1220), onPrimaryContainer = Color(0xFFFFDADB),
    secondary = Color(0xFFB9BCC4), onSecondary = Color(0xFF25272B),
    secondaryContainer = Color(0xFF34363B), onSecondaryContainer = Color(0xFFE3E4E8),
    tertiary = Color(0xFF7AA7FF),
    background = Color(0xFF121214), onBackground = Color(0xFFE6E6E9),
    surface = Color(0xFF1B1B1E), onSurface = Color(0xFFE6E6E9),
    surfaceVariant = Color(0xFF2A2A2E), onSurfaceVariant = Color(0xFFB4B5BB),
    surfaceContainer = Color(0xFF1F1F22), surfaceContainerHigh = Color(0xFF29292D), surfaceContainerLow = Color(0xFF19191B),
    surfaceContainerHighest = Color(0xFF333338), surfaceContainerLowest = Color(0xFF0F0F10),
    outline = Color(0xFF5E5F66), outlineVariant = Color(0xFF3A3B40),
)

enum class ThemeMode { System, Light, Dark }

@Composable
fun isDark(mode: ThemeMode) = when (mode) { ThemeMode.System -> isSystemInDarkTheme(); ThemeMode.Light -> false; ThemeMode.Dark -> true }

@Composable
fun AppTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    val dark = isDark(mode)
    // the status and navigation bar icons follow the app's theme, not only the phone's
    val view = androidx.compose.ui.platform.LocalView.current
    if (!view.isInEditMode) androidx.compose.runtime.SideEffect {
        val window = (view.context as? android.app.Activity)?.window ?: return@SideEffect
        androidx.core.view.WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
    }
    MaterialTheme(colorScheme = if (dark) Dark else Light, content = content)
}

/** Colours offered for markups (same order as the Windows app's palette). */
val MarkupColors = listOf(
    0xFFDC2F3C, 0xFFF97316, 0xFFFFD400, 0xFF16A34A, 0xFF0EA5E9, 0xFF2563EB, 0xFF7C3AED, 0xFFDB2777,
    0xFF111111, 0xFF6B7280, 0xFFFFFFFF, 0xFF8B5A2B,
).map { it.toInt() }
