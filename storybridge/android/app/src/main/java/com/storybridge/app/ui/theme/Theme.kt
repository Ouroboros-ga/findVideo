package com.storybridge.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.storybridge.app.BuildConfig

private val NovelDarkColors = darkColorScheme(
    primary = Color(0xFFF5C469),
    onPrimary = Color(0xFF1A2233),
    primaryContainer = Color(0xFF3A3120),
    onPrimaryContainer = Color(0xFFFFE5B0),
    secondary = Color(0xFF7CA7E8),
    onSecondary = Color(0xFF102038),
    secondaryContainer = Color(0xFF21314B),
    onSecondaryContainer = Color(0xFFD5E4FF),
    background = Color(0xFF0E131D),
    onBackground = Color(0xFFEEF3FB),
    surface = Color(0xFF161E2E),
    onSurface = Color(0xFFEEF3FB),
    surfaceVariant = Color(0xFF212C42),
    onSurfaceVariant = Color(0xFFA9B9D4),
    outline = Color(0xFF364766),
    error = Color(0xFFF28B82),
    onError = Color(0xFF3B0D0C),
    errorContainer = Color(0xFF4A2024),
    onErrorContainer = Color(0xFFFFDAD6),
)

private val TavernDarkColors = darkColorScheme(
    primary = Color(0xFFE58DB5),
    onPrimary = Color(0xFF2B1221),
    primaryContainer = Color(0xFF452236),
    onPrimaryContainer = Color(0xFFFFD8E8),
    secondary = Color(0xFFC59CE8),
    onSecondary = Color(0xFF221333),
    secondaryContainer = Color(0xFF352348),
    onSecondaryContainer = Color(0xFFEDD9FF),
    background = Color(0xFF130E18),
    onBackground = Color(0xFFF5EFFA),
    surface = Color(0xFF1E1526),
    onSurface = Color(0xFFF5EFFA),
    surfaceVariant = Color(0xFF2C2038),
    onSurfaceVariant = Color(0xFFC4B3D4),
    outline = Color(0xFF49365B),
    error = Color(0xFFF28B82),
    onError = Color(0xFF3B0D0C),
    errorContainer = Color(0xFF4A2028),
    onErrorContainer = Color(0xFFFFDAD6),
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF2D4B7A),
    secondary = Color(0xFF8B4C70),
    background = Color(0xFFF9F7F4),
    surface = Color(0xFFFFFFFF),
)

@Composable
fun StoryBridgeTheme(
    darkTheme: Boolean = true,
    workbenchTarget: String = BuildConfig.WORKBENCH_TARGET,
    content: @Composable () -> Unit,
) {
    val colors = when {
        !darkTheme -> LightColors
        workbenchTarget == "tavern" -> TavernDarkColors
        else -> NovelDarkColors
    }
    MaterialTheme(
        colorScheme = colors,
        content = content,
    )
}
