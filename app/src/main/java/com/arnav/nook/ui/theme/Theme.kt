package com.arnav.nook.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Warm, low-glare palette: amber light in a dark room.
private val Dark = darkColorScheme(
    primary = Color(0xFFE0A458),
    onPrimary = Color(0xFF2A1A05),
    primaryContainer = Color(0xFF4A3418),
    onPrimaryContainer = Color(0xFFFFDDB3),
    secondary = Color(0xFFC9B79C),
    onSecondary = Color(0xFF2E2416),
    secondaryContainer = Color(0xFF2B2620),
    onSecondaryContainer = Color(0xFFEDE1CF),
    background = Color(0xFF14120F),
    onBackground = Color(0xFFEDE1CF),
    surface = Color(0xFF14120F),
    onSurface = Color(0xFFEDE1CF),
    surfaceVariant = Color(0xFF2B2620),
    onSurfaceVariant = Color(0xFFB8AC9A),
    surfaceContainer = Color(0xFF1E1A16),
    surfaceContainerHigh = Color(0xFF26211C),
    outline = Color(0xFF5E554A),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
)

private val Light = lightColorScheme(
    primary = Color(0xFF8A5310),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFFFDDB3),
    onPrimaryContainer = Color(0xFF2C1700),
    secondary = Color(0xFF6E5B40),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFF1E6D6),
    onSecondaryContainer = Color(0xFF261A06),
    background = Color(0xFFFBF7F1),
    onBackground = Color(0xFF1F1B16),
    surface = Color(0xFFFBF7F1),
    onSurface = Color(0xFF1F1B16),
    surfaceVariant = Color(0xFFF1E6D6),
    onSurfaceVariant = Color(0xFF51453A),
    surfaceContainer = Color(0xFFF4EEE6),
    surfaceContainerHigh = Color(0xFFEDE6DC),
    outline = Color(0xFF847568),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
)

@Composable
fun NookTheme(darkTheme: Boolean, content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (darkTheme) Dark else Light, content = content)
}
