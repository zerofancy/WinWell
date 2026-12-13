package com.winwell.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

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
    outline = Color(0xFF2E3746),
    error = Color(0xFFFF8A80),
    onError = Color(0xFF3E0A0A),
)

@Composable
fun WinWellTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = WinWellDarkColors,
        content = content,
    )
}
