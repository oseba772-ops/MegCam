package com.megcam.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val MegBlack = Color(0xFF000000)
val MegSurface = Color(0xFF0E1013)
val MegElevated = Color(0xFF171A1F)
val MegBorder = Color(0xFF262A32)
val MegYellow = Color(0xFFFFD738)
val MegBlue = Color(0xFF58A6D8)
val MegRed = Color(0xFFDB3D36)
val MegGreen = Color(0xFF6AAC6F)
val MegWhite = Color(0xFFFFFFFF)
val MegMuted = Color(0xFFA0A7B4)

private val MegCamColorScheme = darkColorScheme(
    primary = MegYellow,
    onPrimary = MegBlack,
    secondary = MegBlue,
    onSecondary = MegBlack,
    tertiary = MegGreen,
    onTertiary = MegBlack,
    background = MegBlack,
    onBackground = MegWhite,
    surface = MegSurface,
    onSurface = MegWhite,
    surfaceVariant = MegElevated,
    onSurfaceVariant = MegMuted,
    error = MegRed,
    onError = MegWhite,
    outline = MegBorder
)

@Composable
fun MegCamTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = MegCamColorScheme,
        content = content
    )
}
