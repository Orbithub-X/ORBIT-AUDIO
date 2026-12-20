package com.orbit.voice

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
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

object OrbitGradients {
    val brand = Brush.horizontalGradient(listOf(Color(0xFF16294D), Color(0xFF1D3560), Color(0xFF2C5A8F), Color(0xFF3E7CB1), Color(0xFF6A7FC4)))
    val brandDark = Brush.horizontalGradient(listOf(Color(0xFF16294D), Color(0xFF1D3560), Color(0xFF2C5A8F), Color(0xFF3E7CB1), Color(0xFF93A5D9)))
    val selected = Brush.horizontalGradient(listOf(Color(0xFFEDF3F9), Color(0xFFE3ECF5), Color(0xFFE8EBF6)))
    val player = Brush.verticalGradient(listOf(Color(0xFF16294D), Color(0xFF1D3560), Color(0xFF2C5A8F)))
}

private val LightColors = lightColorScheme(
    primary = Color(0xFF3E7CB1),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE3ECF5),
    onPrimaryContainer = Color(0xFF1D3560),
    secondary = Color(0xFF5C6675),
    onSecondary = Color.White,
    background = Color(0xFFFAF8F3),
    onBackground = Color(0xFF1B2432),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF1B2432),
    surfaceVariant = Color(0xFFF0EBE2),
    onSurfaceVariant = Color(0xFF5C6675),
    outline = Color(0xFFCFC8BB),
    outlineVariant = Color(0xFFE7E2D8),
    error = Color(0xFFB3261E),
    onError = Color.White
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF7FB3DC),
    onPrimary = Color(0xFF102A3C),
    primaryContainer = Color(0xFF1D3560),
    onPrimaryContainer = Color(0xFFDCEBF5),
    secondary = Color(0xFF9AA6B5),
    onSecondary = Color(0xFF263238),
    background = Color(0xFF10151F),
    onBackground = Color(0xFFE8ECF2),
    surface = Color(0xFF171E2B),
    onSurface = Color(0xFFE8ECF2),
    surfaceVariant = Color(0xFF2A2A2A),
    onSurfaceVariant = Color(0xFF9AA6B5),
    outline = Color(0xFF5A5A5A),
    outlineVariant = Color(0xFF263042),
    error = Color(0xFFF2B8B5),
    onError = Color(0xFF601410)
)

private val OrbitTypography = Typography(
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 28.sp,
        lineHeight = 32.sp
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 22.sp,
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
fun OrbitTheme(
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
