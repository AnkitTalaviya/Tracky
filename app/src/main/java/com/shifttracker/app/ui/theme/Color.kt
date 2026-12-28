package com.shifttracker.app.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

// Spruce green for work and for everything that can be tapped, amber for what needs attention.

internal val LightColors = lightColorScheme(
    primary = Color(0xFF00694D),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFB5EFD7),
    onPrimaryContainer = Color(0xFF003D2B),
    inversePrimary = Color(0xFF7ED8B5),
    secondary = Color(0xFF496459),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFCBE9DC),
    onSecondaryContainer = Color(0xFF203A30),
    tertiary = Color(0xFF7F5700),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFFDDB2),
    onTertiaryContainer = Color(0xFF483000),
    background = Color(0xFFF2F8F5),
    onBackground = Color(0xFF181C1B),
    surface = Color(0xFFF2F8F5),
    onSurface = Color(0xFF181C1B),
    surfaceVariant = Color(0xFFD8E6DF),
    onSurfaceVariant = Color(0xFF424E49),
    surfaceTint = Color(0xFF00694D),
    inverseSurface = Color(0xFF2D312F),
    inverseOnSurface = Color(0xFFECF2EF),
    error = Color(0xFFBC1220),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDED9),
    onErrorContainer = Color(0xFF79000E),
    outline = Color(0xFF6D7A74),
    outlineVariant = Color(0xFFC1CFC9),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFFF5FBF8),
    surfaceDim = Color(0xFFD5DBD9),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFEDF4F1),
    surfaceContainer = Color(0xFFE8EEEB),
    surfaceContainerHigh = Color(0xFFE2E8E5),
    surfaceContainerHighest = Color(0xFFDCE2E0),
)

internal val DarkColors = darkColorScheme(
    primary = Color(0xFF7ED8B5),
    onPrimary = Color(0xFF003324),
    primaryContainer = Color(0xFF094C38),
    onPrimaryContainer = Color(0xFFB5EFD7),
    inversePrimary = Color(0xFF00694D),
    secondary = Color(0xFFAFCDC0),
    onSecondary = Color(0xFF1C352B),
    secondaryContainer = Color(0xFF2D473D),
    onSecondaryContainer = Color(0xFFCBE9DC),
    tertiary = Color(0xFFFBBB51),
    onTertiary = Color(0xFF432C00),
    tertiaryContainer = Color(0xFF5D3E00),
    onTertiaryContainer = Color(0xFFFFDDB2),
    background = Color(0xFF0F1412),
    onBackground = Color(0xFFDEE4E1),
    surface = Color(0xFF0F1412),
    onSurface = Color(0xFFDEE4E1),
    surfaceVariant = Color(0xFF3E4944),
    onSurfaceVariant = Color(0xFFBCCAC3),
    surfaceTint = Color(0xFF7ED8B5),
    inverseSurface = Color(0xFFDEE4E1),
    inverseOnSurface = Color(0xFF2D312F),
    error = Color(0xFFFFB4A8),
    onError = Color(0xFF690008),
    errorContainer = Color(0xFF930014),
    onErrorContainer = Color(0xFFFFDAD4),
    outline = Color(0xFF87948E),
    outlineVariant = Color(0xFF3E4944),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFF353A38),
    surfaceDim = Color(0xFF0F1412),
    surfaceContainerLowest = Color(0xFF09100D),
    surfaceContainerLow = Color(0xFF181C1B),
    surfaceContainer = Color(0xFF1D2220),
    surfaceContainerHigh = Color(0xFF262B29),
    surfaceContainerHighest = Color(0xFF313634),
)

/** The panel on the Home screen while a shift is running. Dark in both themes, so it stands out. */
@Immutable
data class ShiftPanelColors(
    val container: Color,
    val content: Color,
    val mutedContent: Color,
    /** The scheduled part of the rail. A step of the same green as [fill]. */
    val track: Color,
    /** The worked part of the rail. */
    val fill: Color,
)

internal val LightShiftPanel = ShiftPanelColors(
    container = Color(0xFF004A35),
    content = Color(0xFFFFFFFF),
    mutedContent = Color(0xFFB4DACA),
    track = Color(0xFF047154),
    fill = Color(0xFF83DDBA),
)

internal val DarkShiftPanel = ShiftPanelColors(
    container = Color(0xFF003B2A),
    content = Color(0xFFA2FDD9),
    mutedContent = Color(0xFFA4C9B9),
    track = Color(0xFF006147),
    fill = Color(0xFF7ED8B5),
)

val LocalShiftPanelColors = staticCompositionLocalOf { LightShiftPanel }
