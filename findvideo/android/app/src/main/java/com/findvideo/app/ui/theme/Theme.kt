package com.findvideo.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val FindBlue = Color(0xFF1D6EF2)
val FindBlueSoft = Color(0xFFEAF2FF)
val FindTeal = Color(0xFF0F766E)
val FindRed = Color(0xFFD93025)
val FindSurface = Color(0xFFFFFFFF)
val FindBackground = Color(0xFFF5F7FB)
val FindCard = Color(0xFFF8FAFC)
val FindText = Color(0xFF0F172A)
val FindMuted = Color(0xFF64748B)
val FindBorder = Color(0xFFE2E8F0)

private val LightColors = lightColorScheme(
    primary = FindBlue,
    onPrimary = Color.White,
    primaryContainer = FindBlueSoft,
    onPrimaryContainer = FindBlue,
    secondary = FindTeal,
    background = FindBackground,
    onBackground = FindText,
    surface = FindSurface,
    onSurface = FindText,
    surfaceVariant = FindCard,
    onSurfaceVariant = FindMuted,
    outline = FindBorder,
    error = FindRed
)

@Composable
fun FindVideoTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = LightColors,
        content = content
    )
}
