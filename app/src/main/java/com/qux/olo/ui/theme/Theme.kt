package com.qux.olo.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

val OloBlack = Color(0xFF000000)
val OloSurface = Color(0xFF0D1014)
val OloSurfaceElevated = Color(0xFF11161C)
val OloSurfaceHigh = Color(0xFF161D24)
val OloBorder = Color(0xFF1F262E)
val OloBorderBright = Color(0xFF2C3742)
val OloSecondary = Color(0xFF8A96A3)
val OloSecondaryDim = Color(0xFF5D6874)
val OloWhite = Color(0xFFFFFFFF)
val OloAccent = Color(0xFF7CE8FF)
val OloAccentBright = Color(0xFF9EEFFF)
val OloAccentDim = Color(0xFF3FA8BC)
val OloYellow = Color(0xFFFFD84D)
val OloDanger = Color(0xFFFF6B6B)
val OloSuccess = Color(0xFF5BE38A)

private val OloColorScheme = darkColorScheme(
    primary = OloAccent,
    onPrimary = OloBlack,
    primaryContainer = Color(0xFF0E2A33),
    onPrimaryContainer = OloAccentBright,
    secondary = OloSecondary,
    onSecondary = OloBlack,
    secondaryContainer = OloSurfaceHigh,
    onSecondaryContainer = OloWhite,
    tertiary = OloYellow,
    onTertiary = OloBlack,
    background = OloBlack,
    onBackground = OloWhite,
    surface = OloSurface,
    onSurface = OloWhite,
    surfaceVariant = OloSurfaceElevated,
    onSurfaceVariant = OloSecondary,
    outline = OloBorder,
    outlineVariant = OloBorderBright,
    error = OloDanger,
    onError = OloBlack,
    scrim = OloBlack,
)

private val OloTypography = Typography(
    displayLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Black,
        fontSize = 44.sp,
        letterSpacing = 2.sp,
    ),
    displayMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Black,
        fontSize = 32.sp,
        letterSpacing = 1.sp,
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 24.sp,
        letterSpacing = 0.sp,
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 21.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 18.sp,
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        letterSpacing = 0.8.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 10.sp,
        letterSpacing = 1.2.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 9.sp,
        letterSpacing = 1.5.sp,
    ),
)

@Composable
fun OloTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = OloColorScheme,
        typography = OloTypography,
        content = content,
    )
}
