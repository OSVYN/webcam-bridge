package com.wicam.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private val WiCamColorScheme = darkColorScheme(
    primary = WiCamBlue,
    onPrimary = WiCamTextPrimary,
    primaryContainer = WiCamBlueDim,
    secondary = WiCamBlue,
    background = WiCamBlack,
    onBackground = WiCamTextPrimary,
    surface = WiCamCharcoal,
    onSurface = WiCamTextPrimary,
    surfaceVariant = WiCamCharcoalElevated,
    onSurfaceVariant = WiCamTextSecondary,
    error = WiCamRed,
)

private val WiCamTypography = Typography(
    headlineSmall = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 22.sp),
    titleMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 16.sp),
    bodyMedium = TextStyle(fontWeight = FontWeight.Normal, fontSize = 14.sp),
    labelLarge = TextStyle(fontWeight = FontWeight.Medium, fontSize = 14.sp),
    labelSmall = TextStyle(fontWeight = FontWeight.Normal, fontSize = 12.sp),
)

@Composable
fun WiCamTheme(content: @Composable () -> Unit) {
    // Always dark per the design direction, regardless of system setting.
    @Suppress("UNUSED_EXPRESSION")
    isSystemInDarkTheme()
    MaterialTheme(
        colorScheme = WiCamColorScheme,
        typography = WiCamTypography,
        content = content,
    )
}
