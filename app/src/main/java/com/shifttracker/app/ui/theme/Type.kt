package com.shifttracker.app.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.shifttracker.app.R

private val Barlow = FontFamily(
    Font(R.font.barlow_semi_condensed_medium, FontWeight.Medium),
    Font(R.font.barlow_semi_condensed_semibold, FontWeight.SemiBold),
)

/** Gives every digit the same width, so columns of times line up and the timer does not wobble. */
private const val EQUAL_WIDTH_DIGITS = "tnum"

private val base = Typography()

private fun TextStyle.asHeading() =
    copy(fontFamily = Barlow, fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp)

/** Barlow for headings and clock times, the system font for everything that is read as text. */
internal val AppTypography = base.copy(
    displayLarge = base.displayLarge.asHeading(),
    displayMedium = base.displayMedium.asHeading(),
    displaySmall = base.displaySmall.asHeading(),
    headlineLarge = base.headlineLarge.asHeading(),
    headlineMedium = base.headlineMedium.asHeading(),
    headlineSmall = base.headlineSmall.asHeading(),
    titleLarge = base.titleLarge.asHeading(),
)

/** The running time on the Home screen. */
val Typography.timer: TextStyle
    get() = displayLarge.copy(
        fontSize = 76.sp,
        lineHeight = 80.sp,
        fontFeatureSettings = EQUAL_WIDTH_DIGITS,
    )

/** Clock times and durations in lists and fields. */
val Typography.figures: TextStyle
    get() = titleLarge.copy(
        fontWeight = FontWeight.Medium,
        fontSize = 20.sp,
        lineHeight = 26.sp,
        fontFeatureSettings = EQUAL_WIDTH_DIGITS,
    )
