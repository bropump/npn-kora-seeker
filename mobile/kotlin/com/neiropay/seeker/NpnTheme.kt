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
    val heroContainer: Color,
    val onHeroContainer: Color,
    val heroSubtext: Color,
    val heroAccent: Color,
    val onHeroAccent: Color,
    val heroChipContainer: Color,
    val heroBorder: Color,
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
    heroContainer = Color(0xFF174435),
    onHeroContainer = Color(0xFFFFFFFF),
    heroSubtext = Color(0xFFD5EBD9),
    heroAccent = Color(0xFFC7FA9A),
    onHeroAccent = Color(0xFF0E291D),
    heroChipContainer = Color(0xFF235644),
    heroBorder = Color(0xFF2A624E),
    liveDot = Color(0xFF4ADE80),
    warningDot = Color(0xFFFBBF24),
    warningContainer = Color(0xFFFEF3C7),
    onWarningContainer = Color(0xFF78350F),
    successContainer = Color(0xFFD9F7E4),
    onSuccessContainer = Color(0xFF0E3F24),
    successText = Color(0xFF146C3E),
    isDark = false
)

private val DarkExtendedColors = NpnExtendedColors(
    heroContainer = Color(0xFF113025),
    onHeroContainer = Color(0xFFF0FAF2),
    heroSubtext = Color(0xFFB3D2BE),
    heroAccent = Color(0xFFC7FA9A),
    onHeroAccent = Color(0xFF0A2418),
    heroChipContainer = Color(0xFF1B4536),
    heroBorder = Color(0xFF245745),
    liveDot = Color(0xFF4ADE80),
    warningDot = Color(0xFFFBBF24),
    warningContainer = Color(0xFF33260F),
    onWarningContainer = Color(0xFFFDE68A),
    successContainer = Color(0xFF133826),
    onSuccessContainer = Color(0xFFA7F3C2),
    successText = Color(0xFF6EE7A0),
    isDark = true
)

internal val LocalNpnColors = staticCompositionLocalOf { LightExtendedColors }

internal val NpnLightColorScheme = lightColorScheme(
    primary = Color(0xFF174435),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFC7FA9A),
    onPrimaryContainer = Color(0xFF0E291D),
    secondary = Color(0xFF3E634D),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFD5EDC7),
    onSecondaryContainer = Color(0xFF133325),
    tertiary = Color(0xFF2B6353),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFB5F0DC),
    onTertiaryContainer = Color(0xFF082920),
    background = Color(0xFFF6FAF4),
    onBackground = Color(0xFF14231C),
    surface = Color(0xFFF6FAF4),
    onSurface = Color(0xFF14231C),
    surfaceVariant = Color(0xFFE3ECE0),
    onSurfaceVariant = Color(0xFF43554A),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF0F5ED),
    surfaceContainer = Color(0xFFECF2E8),
    surfaceContainerHigh = Color(0xFFE4ECE0),
    surfaceContainerHighest = Color(0xFFDCE6D7),
    outline = Color(0xFF728378),
    outlineVariant = Color(0xFFC8D5C7),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    inverseSurface = Color(0xFF1C2C24),
    inverseOnSurface = Color(0xFFEAF3EA),
    inversePrimary = Color(0xFF8EDBA8)
)

internal val NpnDarkColorScheme = darkColorScheme(
    primary = Color(0xFF8EDBA8),
    onPrimary = Color(0xFF06291A),
    primaryContainer = Color(0xFF174435),
    onPrimaryContainer = Color(0xFFC7FA9A),
    secondary = Color(0xFFA6CFB5),
    onSecondary = Color(0xFF103122),
    secondaryContainer = Color(0xFF1E382C),
    onSecondaryContainer = Color(0xFFCDEBD7),
    tertiary = Color(0xFF96D6C1),
    onTertiary = Color(0xFF072B21),
    tertiaryContainer = Color(0xFF174538),
    onTertiaryContainer = Color(0xFFB8F2DF),
    background = Color(0xFF0D1411),
    onBackground = Color(0xFFE3EFE7),
    surface = Color(0xFF0D1411),
    onSurface = Color(0xFFE3EFE7),
    surfaceVariant = Color(0xFF1D2B24),
    onSurfaceVariant = Color(0xFFA8BBB0),
    surfaceContainerLowest = Color(0xFF080E0B),
    surfaceContainerLow = Color(0xFF111A16),
    surfaceContainer = Color(0xFF141E1A),
    surfaceContainerHigh = Color(0xFF1B2822),
    surfaceContainerHighest = Color(0xFF23332C),
    outline = Color(0xFF6B8075),
    outlineVariant = Color(0xFF2A3B32),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF6B1615),
    onErrorContainer = Color(0xFFFFDAD6),
    inverseSurface = Color(0xFFE3EFE7),
    inverseOnSurface = Color(0xFF15221B),
    inversePrimary = Color(0xFF174435)
)

private val NpnTypography = Typography(
    headlineLarge = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 30.sp,
        lineHeight = 36.sp,
        letterSpacing = (-0.5).sp
    ),
    headlineMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 26.sp,
        lineHeight = 32.sp,
        letterSpacing = (-0.3).sp
    ),
    headlineSmall = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.2).sp
    ),
    titleLarge = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 26.sp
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
