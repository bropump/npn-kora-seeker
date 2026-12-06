package com.neiropay.seeker

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

@Immutable
internal data class NpnExtendedColors(
    val heroStart: Color,
    val heroMid: Color,
    val heroEnd: Color,
    val heroGlowPrimary: Color,
    val heroGlowSecondary: Color,
    val onHeroContainer: Color,
    val heroSubtext: Color,
    val heroAccent: Color,
    val onHeroAccent: Color,
    val heroGlass: Color,
    val heroGlassBorder: Color,
    val solTileContainer: Color,
    val solIconBg: Color,
    val solIconFg: Color,
    val neiroTileContainer: Color,
    val neiroIconBg: Color,
    val neiroIconFg: Color,
    val swapWellBg: Color,
    val swapWellFg: Color,
    val withdrawWellBg: Color,
    val withdrawWellFg: Color,
    val liveDot: Color,
    val warningDot: Color,
    val warningContainer: Color,
    val onWarningContainer: Color,
    val successContainer: Color,
    val onSuccessContainer: Color,
    val successText: Color,
    val isDark: Boolean
)

private val LightExtendedColors = NpnExtendedColors(
    heroStart = Color(0xFF0A3A2B),
    heroMid = Color(0xFF145B43),
    heroEnd = Color(0xFF1D7452),
    heroGlowPrimary = Color(0x40C7FA9A),
    heroGlowSecondary = Color(0x285EEAD4),
    onHeroContainer = Color(0xFFFFFFFF),
    heroSubtext = Color(0xFFD6F0DC),
    heroAccent = Color(0xFFC7FA9A),
    onHeroAccent = Color(0xFF092418),
    heroGlass = Color(0x24FFFFFF),
    heroGlassBorder = Color(0x36FFFFFF),
    solTileContainer = Color(0xFFE7F5ED),
    solIconBg = Color(0xFFC5EBD7),
    solIconFg = Color(0xFF0D593A),
    neiroTileContainer = Color(0xFFF2F7E1),
    neiroIconBg = Color(0xFFDFEEB8),
    neiroIconFg = Color(0xFF3E5611),
    swapWellBg = Color(0xFFFEF0C7),
    swapWellFg = Color(0xFF854D0E),
    withdrawWellBg = Color(0xFFD5F2EB),
    withdrawWellFg = Color(0xFF0F574A),
    liveDot = Color(0xFF4ADE80),
    warningDot = Color(0xFFFBBF24),
    warningContainer = Color(0xFFFEF3C7),
    onWarningContainer = Color(0xFF78350F),
    successContainer = Color(0xFFD6F5E3),
    onSuccessContainer = Color(0xFF0B4226),
    successText = Color(0xFF126E3E),
    isDark = false
)

private val DarkExtendedColors = NpnExtendedColors(
    heroStart = Color(0xFF082E22),
    heroMid = Color(0xFF114D39),
    heroEnd = Color(0xFF1A6849),
    heroGlowPrimary = Color(0x38C7FA9A),
    heroGlowSecondary = Color(0x2434D399),
    onHeroContainer = Color(0xFFF3FBF5),
    heroSubtext = Color(0xFFC2E0CC),
    heroAccent = Color(0xFFC7FA9A),
    onHeroAccent = Color(0xFF072115),
    heroGlass = Color(0x22FFFFFF),
    heroGlassBorder = Color(0x30FFFFFF),
    solTileContainer = Color(0xFF12231D),
    solIconBg = Color(0xFF1B3B2F),
    solIconFg = Color(0xFF7BE8B0),
    neiroTileContainer = Color(0xFF1A2215),
    neiroIconBg = Color(0xFF2B3A1D),
    neiroIconFg = Color(0xFFD4FA9A),
    swapWellBg = Color(0xFF2D2512),
    swapWellFg = Color(0xFFFDE07A),
    withdrawWellBg = Color(0xFF132D2A),
    withdrawWellFg = Color(0xFF81E6D9),
    liveDot = Color(0xFF4ADE80),
    warningDot = Color(0xFFFBBF24),
    warningContainer = Color(0xFF33260F),
    onWarningContainer = Color(0xFFFDE68A),
    successContainer = Color(0xFF133624),
    onSuccessContainer = Color(0xFFA7F3C2),
    successText = Color(0xFF6EE7A0),
    isDark = true
)

internal val LocalNpnColors = staticCompositionLocalOf { LightExtendedColors }

internal val NpnLightColorScheme = lightColorScheme(
    primary = Color(0xFF14523C),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFC7FA9A),
    onPrimaryContainer = Color(0xFF0B271A),
    secondary = Color(0xFF3B634C),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFD5EDC7),
    onSecondaryContainer = Color(0xFF113224),
    tertiary = Color(0xFF1E6655),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFB5F0DC),
    onTertiaryContainer = Color(0xFF082920),
    background = Color(0xFFF5F9F3),
    onBackground = Color(0xFF12211A),
    surface = Color(0xFFF5F9F3),
    onSurface = Color(0xFF12211A),
    surfaceVariant = Color(0xFFE2ECE0),
    onSurfaceVariant = Color(0xFF45584D),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFEEF4EC),
    surfaceContainerHigh = Color(0xFFE5EDE3),
    surfaceContainerHighest = Color(0xFFDAE5D8),
    outline = Color(0xFF728378),
    outlineVariant = Color(0xFFCDD9CC),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    inverseSurface = Color(0xFF1B2B23),
    inverseOnSurface = Color(0xFFEAF3EA),
    inversePrimary = Color(0xFF8EDBA8)
)

internal val NpnDarkColorScheme = darkColorScheme(
    primary = Color(0xFF8BE0A8),
    onPrimary = Color(0xFF052718),
    primaryContainer = Color(0xFF154534),
    onPrimaryContainer = Color(0xFFC7FA9A),
    secondary = Color(0xFFA6CFB5),
    onSecondary = Color(0xFF103122),
    secondaryContainer = Color(0xFF1B3529),
    onSecondaryContainer = Color(0xFFCDEBD7),
    tertiary = Color(0xFF8CE0C7),
    onTertiary = Color(0xFF072B21),
    tertiaryContainer = Color(0xFF144035),
    onTertiaryContainer = Color(0xFFB8F2DF),
    background = Color(0xFF09100D),
    onBackground = Color(0xFFE8F3EC),
    surface = Color(0xFF09100D),
    onSurface = Color(0xFFE8F3EC),
    surfaceVariant = Color(0xFF1B2922),
    onSurfaceVariant = Color(0xFF9FB5A9),
    surfaceContainerLowest = Color(0xFF060B09),
    surfaceContainerLow = Color(0xFF111B16),
    surfaceContainer = Color(0xFF16221C),
    surfaceContainerHigh = Color(0xFF1D2C25),
    surfaceContainerHighest = Color(0xFF25372F),
    outline = Color(0xFF6B8075),
    outlineVariant = Color(0xFF263830),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF5A1A19),
    onErrorContainer = Color(0xFFFFDAD6),
    inverseSurface = Color(0xFFE8F3EC),
    inverseOnSurface = Color(0xFF121F18),
    inversePrimary = Color(0xFF14523C)
)

private val NpnTypography = Typography(
    displaySmall = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 34.sp,
        lineHeight = 40.sp,
        letterSpacing = (-0.8).sp
    ),
    headlineLarge = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 30.sp,
        lineHeight = 36.sp,
        letterSpacing = (-0.6).sp
    ),
    headlineMedium = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 25.sp,
        lineHeight = 31.sp,
        letterSpacing = (-0.4).sp
    ),
    headlineSmall = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 21.sp,
        lineHeight = 27.sp,
        letterSpacing = (-0.2).sp
    ),
    titleLarge = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 19.sp,
        lineHeight = 25.sp
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp
    ),
    titleSmall = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    bodyLarge = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 24.sp
    ),
    bodyMedium = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    bodySmall = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 17.sp
    ),
    labelLarge = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    labelMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 12.sp,
        lineHeight = 16.sp
    ),
    labelSmall = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.4.sp
    )
)

internal fun TextStyle.tabular(): TextStyle = copy(fontFeatureSettings = "tnum")

internal fun TextStyle.mono(): TextStyle = copy(fontFamily = FontFamily.Monospace, fontFeatureSettings = "tnum")

@Composable
internal fun NpnTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) NpnDarkColorScheme else NpnLightColorScheme
    val extended = if (darkTheme) DarkExtendedColors else LightExtendedColors
    CompositionLocalProvider(LocalNpnColors provides extended) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = NpnTypography,
            content = content
        )
    }
}
