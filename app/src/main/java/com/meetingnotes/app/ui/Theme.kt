package com.meetingnotes.app.ui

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
import com.meetingnotes.app.data.AppFontFamily
import com.meetingnotes.app.data.FontScale
import com.meetingnotes.app.data.ThemeMode

/**
 * Brand design system: warm ink + amber (primary), teal (AI/minutes accent),
 * rose (recording/destructive). Deliberately NOT dynamic color: production apps
 * carry a consistent identity in both light and dark mode.
 *
 * Reading text (transcripts, minutes, participant feed) is uniformly
 * [Typography.bodyLarge] (16sp base) across the whole app; hierarchy above it
 * uses title/headline styles, below it label styles for meta/chips only.
 */
private val DarkColors = darkColorScheme(
    primary = Color(0xFFE3B04B),
    onPrimary = Color(0xFF2A1D03),
    primaryContainer = Color(0xFF5C4710),
    onPrimaryContainer = Color(0xFFFFDFA3),
    secondary = Color(0xFF5FD4B4),
    onSecondary = Color(0xFF053B2E),
    secondaryContainer = Color(0xFF14423A),
    onSecondaryContainer = Color(0xFFB9F0DF),
    tertiary = Color(0xFFF092A8),
    onTertiary = Color(0xFF3D0A16),
    tertiaryContainer = Color(0xFF5A2432),
    onTertiaryContainer = Color(0xFFFFD9E0),
    background = Color(0xFF101216),
    onBackground = Color(0xFFEDEFF3),
    surface = Color(0xFF171A20),
    onSurface = Color(0xFFEDEFF3),
    surfaceVariant = Color(0xFF23262E),
    onSurfaceVariant = Color(0xFFA7ADB8),
    outline = Color(0xFF3B404C),
    outlineVariant = Color(0xFF2B2F38),
    error = Color(0xFFFF9A8A),
    onError = Color(0xFF3D0D08),
    errorContainer = Color(0xFF4A231E),
    onErrorContainer = Color(0xFFFFDAD3),
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF8A6116),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFF7E3B0),
    onPrimaryContainer = Color(0xFF4A3603),
    secondary = Color(0xFF0E7A67),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFCDEFE6),
    onSecondaryContainer = Color(0xFF063F35),
    tertiary = Color(0xFFB23A48),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFDAD9),
    onTertiaryContainer = Color(0xFF5F1015),
    background = Color(0xFFFAF7F1),
    onBackground = Color(0xFF1D1A14),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF1D1A14),
    surfaceVariant = Color(0xFFF0E9DA),
    onSurfaceVariant = Color(0xFF6E6759),
    outline = Color(0xFFDDD3BE),
    outlineVariant = Color(0xFFECE3D0),
    error = Color(0xFFB3261E),
    onError = Color.White,
    errorContainer = Color(0xFFF9DEDC),
    onErrorContainer = Color(0xFF410E0B),
)

/**
 * Flexoki Light: warm offwhite paper (#FFFCF0), ink text and blue accent from
 * Steph Ango's Flexoki palette, matching the omalauncher flexoki-light theme.
 */
private val FlexokiLightColors = lightColorScheme(
    primary = Color(0xFF205EA6),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCE7F2),
    onPrimaryContainer = Color(0xFF0B2C4D),
    inversePrimary = Color(0xFF9DBFDF),
    secondary = Color(0xFF24837B),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD9EBE7),
    onSecondaryContainer = Color(0xFF0A3A35),
    tertiary = Color(0xFFA02F6F),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFF5DFE9),
    onTertiaryContainer = Color(0xFF4B1032),
    background = Color(0xFFFFFCF0),
    onBackground = Color(0xFF100F0F),
    surface = Color(0xFFFFFCF0),
    onSurface = Color(0xFF100F0F),
    surfaceVariant = Color(0xFFF2EFE4),
    onSurfaceVariant = Color(0xFF6F6E69),
    surfaceTint = Color(0xFF205EA6),
    inverseSurface = Color(0xFF2E2D2B),
    inverseOnSurface = Color(0xFFF2EFE4),
    error = Color(0xFFAF3029),
    onError = Color.White,
    errorContainer = Color(0xFFF7DED9),
    onErrorContainer = Color(0xFF4A100C),
    outline = Color(0xFFCECDC3),
    outlineVariant = Color(0xFFE6E4D9),
    scrim = Color(0xFF100F0F),
    surfaceBright = Color(0xFFFFFCF0),
    surfaceContainerLowest = Color(0xFFFFFCF0),
    surfaceContainerLow = Color(0xFFFFFCF0),
    surfaceContainer = Color(0xFFF2EFE4),
    surfaceContainerHigh = Color(0xFFF2EFE4),
    surfaceContainerHighest = Color(0xFFE6E4D9),
    surfaceDim = Color(0xFFE6E4D9),
)

private val BaseTypography = Typography(
    headlineSmall = TextStyle(fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold),
    titleLarge = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 17.sp, lineHeight = 23.sp, fontWeight = FontWeight.SemiBold),
    titleSmall = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontSize = 15.sp, lineHeight = 22.sp),
    bodySmall = TextStyle(fontSize = 13.sp, lineHeight = 18.sp),
    labelLarge = TextStyle(fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold),
    labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.SemiBold),
)

/** Applies the user's font family + size scale uniformly to every text style. */
private fun scaledTypography(scale: Float, family: AppFontFamily): Typography {
    val fontFamily = when (family) {
        AppFontFamily.SANS -> FontFamily.SansSerif
        AppFontFamily.SERIF -> FontFamily.Serif
        AppFontFamily.MONO -> FontFamily.Monospace
    }
    fun TextStyle.scaled() = copy(
        fontFamily = fontFamily,
        fontSize = fontSize * scale,
        lineHeight = lineHeight * scale,
    )
    return Typography(
        displayLarge = BaseTypography.displayLarge.scaled(),
        displayMedium = BaseTypography.displayMedium.scaled(),
        displaySmall = BaseTypography.displaySmall.scaled(),
        headlineLarge = BaseTypography.headlineLarge.scaled(),
        headlineMedium = BaseTypography.headlineMedium.scaled(),
        headlineSmall = BaseTypography.headlineSmall.scaled(),
        titleLarge = BaseTypography.titleLarge.scaled(),
        titleMedium = BaseTypography.titleMedium.scaled(),
        titleSmall = BaseTypography.titleSmall.scaled(),
        bodyLarge = BaseTypography.bodyLarge.scaled(),
        bodyMedium = BaseTypography.bodyMedium.scaled(),
        bodySmall = BaseTypography.bodySmall.scaled(),
        labelLarge = BaseTypography.labelLarge.scaled(),
        labelMedium = BaseTypography.labelMedium.scaled(),
        labelSmall = BaseTypography.labelSmall.scaled(),
    )
}

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun MeetingNotesTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    fontScale: FontScale = FontScale.MEDIUM,
    fontFamily: AppFontFamily = AppFontFamily.SANS,
    content: @Composable () -> Unit,
) {
    val dark = themeMode.isDark(isSystemInDarkTheme())
    val colorScheme = when (themeMode) {
        ThemeMode.FLEXOKI_LIGHT -> FlexokiLightColors
        else -> if (dark) DarkColors else LightColors
    }
    MaterialTheme(
        colorScheme = colorScheme,
        typography = scaledTypography(fontScale.factor, fontFamily),
        shapes = AppShapes,
        content = content,
    )
}
