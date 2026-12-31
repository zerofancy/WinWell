package com.winwell.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.winwell.config.ThemeMode
import com.winwell.platform.DesktopPlatform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

@Immutable
data class WinWellExtendedColors(
    val previewCanvasBackground: Color,
    val previewFrameBorder: Color,
    val previewBadgeContainer: Color,
)

private val WinWellDarkExtendedColors = WinWellExtendedColors(
    previewCanvasBackground = Color(0xFF0A0C10),
    previewFrameBorder = Color(0x24FFFFFF),
    previewBadgeContainer = Color(0xCC12161E),
)

private val WinWellLightExtendedColors = WinWellExtendedColors(
    previewCanvasBackground = Color(0xFFE4ECF5),
    previewFrameBorder = Color(0x24131B26),
    previewBadgeContainer = Color(0xE8FFFFFF),
)

val LocalWinWellColors = staticCompositionLocalOf { WinWellDarkExtendedColors }

private val WinWellDarkColors = darkColorScheme(
    primary = Color(0xFF7CC4FA),
    onPrimary = Color(0xFF0A2438),
    primaryContainer = Color(0xFF1A3D5C),
    onPrimaryContainer = Color(0xFFD4ECFF),
    secondary = Color(0xFFA7B8D0),
    onSecondary = Color(0xFF142130),
    secondaryContainer = Color(0xFF233042),
    onSecondaryContainer = Color(0xFFD9E6F7),
    background = Color(0xFF101318),
    onBackground = Color(0xFFE7ECF3),
    surface = Color(0xFF161A22),
    onSurface = Color(0xFFE7ECF3),
    surfaceVariant = Color(0xFF1F2530),
    onSurfaceVariant = Color(0xFFA0AEC0),
    surfaceContainerLowest = Color(0xFF0C0F14),
    surfaceContainerLow = Color(0xFF13171F),
    surfaceContainer = Color(0xFF161A22),
    surfaceContainerHigh = Color(0xFF1C222C),
    surfaceContainerHighest = Color(0xFF232A36),
    outline = Color(0xFF2E3746),
    outlineVariant = Color(0xFF242C39),
    error = Color(0xFFFF8A80),
    onError = Color(0xFF3E0A0A),
)

private val WinWellLightColors = lightColorScheme(
    primary = Color(0xFF1E6FB8),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD8ECFF),
    onPrimaryContainer = Color(0xFF0C3152),
    secondary = Color(0xFF4A607A),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE1ECF8),
    onSecondaryContainer = Color(0xFF14314D),
    background = Color(0xFFF3F6FA),
    onBackground = Color(0xFF131B26),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF131B26),
    surfaceVariant = Color(0xFFE9EFF7),
    onSurfaceVariant = Color(0xFF526277),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF7F9FC),
    surfaceContainer = Color(0xFFF0F4F9),
    surfaceContainerHigh = Color(0xFFE8EEF6),
    surfaceContainerHighest = Color(0xFFDFE7F2),
    outline = Color(0xFFCBD6E5),
    outlineVariant = Color(0xFFDCE4EF),
    error = Color(0xFFC93B36),
    onError = Color(0xFFFFFFFF),
)

fun resolveIsDarkTheme(themeMode: ThemeMode, systemIsDark: Boolean): Boolean = when (themeMode) {
    ThemeMode.SYSTEM -> systemIsDark
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

@Composable
fun rememberIsDarkTheme(themeMode: ThemeMode): Boolean {
    val composeSystemDark = isSystemInDarkTheme()
    var systemDark by remember { mutableStateOf(composeSystemDark) }

    LaunchedEffect(composeSystemDark) {
        systemDark = withContext(Dispatchers.IO) { DesktopPlatform.isSystemDarkTheme() }
    }

    LaunchedEffect(themeMode) {
        if (themeMode != ThemeMode.SYSTEM) return@LaunchedEffect
        while (isActive) {
            systemDark = withContext(Dispatchers.IO) { DesktopPlatform.isSystemDarkTheme() }
            delay(2_000)
        }
    }

    return resolveIsDarkTheme(themeMode, systemDark)
}

@Composable
fun WinWellTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) WinWellDarkColors else WinWellLightColors
    val extendedColors = if (darkTheme) WinWellDarkExtendedColors else WinWellLightExtendedColors
    CompositionLocalProvider(LocalWinWellColors provides extendedColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            content = content,
        )
    }
}
