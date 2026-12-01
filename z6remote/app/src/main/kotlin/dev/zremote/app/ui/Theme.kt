package dev.zremote.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Amber = Color(0xFFF2C230)
val OkGreen = Color(0xFF5BD46B)
val ErrorRed = Color(0xFFFF5A4F)

/** Thème sombre fixe : lisible en extérieur comme de nuit, sans éblouir le photographe. */
private val scheme = darkColorScheme(
    primary = Amber,
    onPrimary = Color(0xFF1B1F24),
    primaryContainer = Color(0xFF4A3D0C),
    onPrimaryContainer = Color(0xFFFFE8A3),
    secondaryContainer = Color(0xFF2C3138),
    onSecondaryContainer = Color(0xFFE8EAED),
    surface = Color(0xFF101215),
    onSurface = Color(0xFFE8EAED),
    surfaceVariant = Color(0xFF22262C),
    onSurfaceVariant = Color(0xFFB9BEC6),
    background = Color(0xFF000000),
    onBackground = Color(0xFFE8EAED),
    error = ErrorRed,
)

@Composable
fun ZRemoteTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = scheme, content = content)
