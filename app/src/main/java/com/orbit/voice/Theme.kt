package com.orbit.voice

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

object OrbitSpacing {
    val page = 20.dp
    val section = 24.dp
    val item = 12.dp
    val compact = 8.dp
    val minTouchTarget = 48.dp
}

private val LightColors = lightColorScheme(
    primary = Color(0xFF2F6F9F),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCEBF5),
    onPrimaryContainer = Color(0xFF17384F),
    secondary = Color(0xFF5B6B73),
    onSecondary = Color.White,
    background = Color(0xFFFAF7F1),
    onBackground = Color(0xFF22211F),
    surface = Color(0xFFFFFCF7),
    onSurface = Color(0xFF22211F),
    surfaceVariant = Color(0xFFF0EBE2),
    onSurfaceVariant = Color(0xFF5F5B54),
    outline = Color(0xFFCFC8BB),
    outlineVariant = Color(0xFFE3DDD2),
    error = Color(0xFFB3261E),
    onError = Color.White
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF8FC3E8),
    onPrimary = Color(0xFF102A3C),
    primaryContainer = Color(0xFF24465E),
    onPrimaryContainer = Color(0xFFDCEBF5),
    secondary = Color(0xFFB8C2C8),
    onSecondary = Color(0xFF263238),
    background = Color(0xFF171717),
    onBackground = Color(0xFFF2EFE9),
    surface = Color(0xFF1E1E1E),
    onSurface = Color(0xFFF2EFE9),
    surfaceVariant = Color(0xFF2A2A2A),
    onSurfaceVariant = Color(0xFFC9C4BA),
    outline = Color(0xFF5A5A5A),
    outlineVariant = Color(0xFF383838),
    error = Color(0xFFF2B8B5),
    onError = Color(0xFF601410)
)

private val OrbitTypography = Typography(
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 24.sp,
        lineHeight = 32.sp
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 20.sp,
        lineHeight = 28.sp
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 16.sp,
        lineHeight = 24.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 26.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 24.sp
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 20.sp
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp
    )
)

private val OrbitShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(6.dp),
    medium = RoundedCornerShape(8.dp),
    large = RoundedCornerShape(12.dp)
)

@Composable
fun OrbitAudioTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        typography = OrbitTypography,
        shapes = OrbitShapes,
        content = content
    )
}
