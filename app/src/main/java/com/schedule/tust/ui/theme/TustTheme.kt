package com.schedule.tust.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

private val LightColors = lightColorScheme(
    primary = Color(0xFF155EEF),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCE7FF),
    onPrimaryContainer = Color(0xFF001B4D),
    secondary = Color(0xFF0E9384),
    background = Color(0xFFF6F8FC),
    surface = Color.White,
    surfaceVariant = Color(0xFFEAF0F8),
    onSurface = Color(0xFF172033),
    onSurfaceVariant = Color(0xFF5B667A),
    outline = Color(0xFFC8D2E1),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFA9C4FF),
    onPrimary = Color(0xFF002B6B),
    primaryContainer = Color(0xFF16418F),
    onPrimaryContainer = Color(0xFFDCE7FF),
    secondary = Color(0xFF73D7C9),
    background = Color(0xFF0E1420),
    surface = Color(0xFF151E2D),
    surfaceVariant = Color(0xFF202C3E),
    onSurface = Color(0xFFE6ECF5),
    onSurfaceVariant = Color(0xFFB4C0D2),
    outline = Color(0xFF526176),
)

@Composable
fun TustTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val context = LocalContext.current
    val colors = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else {
        if (dark) DarkColors else LightColors
    }
    MaterialTheme(colorScheme = colors, content = content)
}
