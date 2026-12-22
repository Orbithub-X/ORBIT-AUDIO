package com.orbit.voice

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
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
    val card = 16.dp
    val rowVertical = 12.dp
    val divider = 1.dp
    val minTouchTarget = 48.dp
}

object OrbitColors {
    val navy900 = Color(0xFF16294D)
    val navy800 = Color(0xFF1D3560)
    val blue600 = Color(0xFF2C5A8F)
    val blue500 = Color(0xFF3E7CB1)
    val violetEnd = Color(0xFF6A7FC4)
    val paper = Color(0xFFFAF8F3)
    val selectedContainerLight = Color(0xFFE3ECF5)
}

object OrbitGradients {
    val brand = Brush.horizontalGradient(listOf(Color(0xFF16294D), Color(0xFF1D3560), Color(0xFF2C5A8F), Color(0xFF3E7CB1), Color(0xFF6A7FC4)))
    val brandDark = Brush.horizontalGradient(listOf(Color(0xFF16294D), Color(0xFF1D3560), Color(0xFF2C5A8F), Color(0xFF356A9E)))
    val selected = Brush.horizontalGradient(listOf(Color(0xFFEDF3F9), Color(0xFFE3ECF5), Color(0xFFE8EBF6)))
    val selectedDark = Brush.horizontalGradient(listOf(Color(0xFF1D3560), Color(0xFF243A5E), Color(0xFF2C3E66)))
    val player = Brush.verticalGradient(listOf(Color(0xFF16294D), Color(0xFF1D3560), Color(0xFF2C5A8F)))
}

private val LightColors = lightColorScheme(
    primary = OrbitColors.navy800,
    onPrimary = Color.White,
    primaryContainer = OrbitColors.selectedContainerLight,
    onPrimaryContainer = OrbitColors.navy900,
    secondary = OrbitColors.blue600,
    onSecondary = Color.White,
    secondaryContainer = OrbitColors.selectedContainerLight,
    onSecondaryContainer = OrbitColors.navy900,
    tertiary = OrbitColors.blue500,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFE8EBF6),
    onTertiaryContainer = OrbitColors.navy900,
    background = OrbitColors.paper,
    onBackground = Color(0xFF1B2432),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF1B2432),
    surfaceVariant = Color(0xFFF0EBE2),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFAF8F3),
    surfaceContainer = Color(0xFFF4F1EA),
    surfaceContainerHigh = Color(0xFFEDF3F9),
    surfaceContainerHighest = Color(0xFFE3ECF5),
    onSurfaceVariant = Color(0xFF5C6675),
    outline = Color(0xFFCFC8BB),
    outlineVariant = Color(0xFFE7E2D8),
    error = Color(0xFFB3261E),
    onError = Color.White,
    surfaceTint = Color.Transparent,
    scrim = Color(0xFF1B2432),
    errorContainer = Color(0xFFF6E3E0),
    onErrorContainer = Color(0xFF7A1F1A)
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF7FB3DC),
    onPrimary = Color(0xFF102A3C),
    primaryContainer = Color(0xFF243A5E),
    onPrimaryContainer = Color(0xFFDCEBF5),
    secondary = Color(0xFF9AA6B5),
    onSecondary = Color(0xFF16294D),
    secondaryContainer = Color(0xFF243A5E),
    onSecondaryContainer = Color(0xFFDCEBF5),
    tertiary = Color(0xFF93A5D9),
    onTertiary = Color(0xFF16294D),
    tertiaryContainer = Color(0xFF2C3E66),
    onTertiaryContainer = Color(0xFFE8EBF6),
    background = Color(0xFF10151F),
    onBackground = Color(0xFFE8ECF2),
    surface = Color(0xFF1A2436),
    onSurface = Color(0xFFE8ECF2),
    surfaceVariant = Color(0xFF1E2A3D),
    surfaceContainerLowest = Color(0xFF10151F),
    surfaceContainerLow = Color(0xFF171E2B),
    surfaceContainer = Color(0xFF1B2638),
    surfaceContainerHigh = Color(0xFF1F2C42),
    surfaceContainerHighest = Color(0xFF2C3E66),
    onSurfaceVariant = Color(0xFFB8C4D4),
    outline = Color(0xFF5E7CA3),
    outlineVariant = Color(0xFF3D5578),
    surfaceTint = Color.Transparent,
    scrim = Color(0xFF05080E),
    error = Color(0xFFFFB4AB),
    errorContainer = Color(0xFF5C1A16),
    onErrorContainer = Color(0xFFFFDAD6),
    onError = Color(0xFF601410)
)

private val OrbitTypography = Typography(
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 28.sp,
        lineHeight = 34.sp,
        letterSpacing = (-0.5).sp
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.25).sp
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
    titleSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 15.sp,
        lineHeight = 22.sp
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 18.sp
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 16.sp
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
    large = RoundedCornerShape(12.dp),
    extraLarge = RoundedCornerShape(24.dp)
)

@Composable
fun OrbitTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    CompositionLocalProvider(LocalOrbitDarkTheme provides darkTheme) {
        MaterialTheme(
            colorScheme = if (darkTheme) DarkColors else LightColors,
            typography = OrbitTypography,
            shapes = OrbitShapes,
            content = content
        )
    }
}

val LocalOrbitDarkTheme = compositionLocalOf { false }

@Composable
fun selectedGradient(): Brush =
    if (LocalOrbitDarkTheme.current) OrbitGradients.selectedDark else OrbitGradients.selected

@Composable
fun brandGradient(): Brush =
    if (LocalOrbitDarkTheme.current) OrbitGradients.brandDark else OrbitGradients.brand
