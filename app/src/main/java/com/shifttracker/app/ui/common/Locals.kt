package com.shifttracker.app.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.shifttracker.app.AppContainer
import com.shifttracker.app.container
import com.shifttracker.app.format.Formats
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import java.time.Duration
import java.time.Instant

val LocalFormats = staticCompositionLocalOf<Formats> { error("No Formats provided") }

/** A view model that gets what it needs from the app's container. */
@Composable
inline fun <reified T : ViewModel> appViewModel(crossinline create: (AppContainer) -> T): T {
    val container = LocalContext.current.container
    return viewModel { create(container) }
}

/** The current time, renewed every [interval] while the screen is visible. */
@Composable
fun rememberNow(interval: Duration = Duration.ofSeconds(20)): State<Instant> {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    return produceState(Instant.now(), interval, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                value = Instant.now()
                delay(interval.toMillis())
            }
        }
    }
}

/** Keeps a half-filled form when Android closes the app in the background. */
inline fun <reified T> jsonSaver(): Saver<T, String> = Saver(
    save = { Json.encodeToString(it) },
    restore = { Json.decodeFromString<T>(it) },
)
