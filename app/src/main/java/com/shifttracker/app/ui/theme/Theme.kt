package com.shifttracker.app.ui.theme

import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import com.shifttracker.app.model.Appearance

/** Behind the buttons of phones without gesture navigation. The same as the platform's own. */
private val LightScrim = Color.argb(0xe6, 0xff, 0xff, 0xff)
private val DarkScrim = Color.argb(0x80, 0x1b, 0x1b, 0x1b)

@Composable
fun ComponentActivity.ShiftTrackerTheme(
    appearance: Appearance,
    content: @Composable () -> Unit,
) {
    val darkTheme = when (appearance) {
        Appearance.SYSTEM -> isSystemInDarkTheme()
        Appearance.LIGHT -> false
        Appearance.DARK -> true
    }
    // The icons of the status bar must stand out from the app, not from the rest of the phone.
    LaunchedEffect(darkTheme) {
        enableEdgeToEdge(
            SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { darkTheme },
            SystemBarStyle.auto(LightScrim, DarkScrim) { darkTheme },
        )
    }
    CompositionLocalProvider(
        LocalShiftPanelColors provides if (darkTheme) DarkShiftPanel else LightShiftPanel,
    ) {
        MaterialTheme(
            colorScheme = if (darkTheme) DarkColors else LightColors,
            typography = AppTypography,
            content = content,
        )
    }
}
