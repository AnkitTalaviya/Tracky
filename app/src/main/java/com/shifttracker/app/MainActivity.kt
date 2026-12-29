package com.shifttracker.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.location.LocationManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.lifecycleScope
import com.shifttracker.app.format.Formats
import com.shifttracker.app.model.Appearance
import com.shifttracker.app.tracking.SyncReason
import com.shifttracker.app.ui.MainScreen
import com.shifttracker.app.ui.common.LocalFormats
import com.shifttracker.app.ui.theme.ShiftTrackerTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private var openRequest by mutableStateOf<OpenRequest?>(null)
    private var formats by mutableStateOf<Formats?>(null)

    /** Null until it is read. The splash screen stays that long, so the wrong colours never flash. */
    private var appearance by mutableStateOf<Appearance?>(null)

    /** Switching location on or off in the quick settings shows up in the app right away. */
    private val locationSwitched = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = checkTracking()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen().setKeepOnScreenCondition { appearance == null }
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) openRequest = OpenRequest.from(intent)
        formats = Formats.of(this)
        lifecycleScope.launch { container.settings.appearance.collect { appearance = it } }
        setContent {
            val chosen = appearance ?: return@setContent
            CompositionLocalProvider(LocalFormats provides checkNotNull(formats)) {
                ShiftTrackerTheme(chosen) {
                    MainScreen(openRequest, onRequestHandled = { openRequest = null })
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        openRequest = OpenRequest.from(intent)
    }

    override fun onStart() {
        super.onStart()
        container.isAppVisible = true
        // Switching between 12 and 24 hours does not restart the activity.
        formats = Formats.of(this)
        ContextCompat.registerReceiver(
            this,
            locationSwitched,
            IntentFilter(LocationManager.PROVIDERS_CHANGED_ACTION),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    /** Also runs after a permission dialog closes, which does not stop the activity. */
    override fun onResume() {
        super.onResume()
        checkTracking()
    }

    override fun onStop() {
        unregisterReceiver(locationSwitched)
        container.isAppVisible = false
        super.onStop()
    }

    private fun checkTracking() {
        val container = container
        container.scope.launch {
            container.trackingStatus.refresh()
            container.engine.processDue()
            container.plans.syncReminders()
            container.shared.refresh()
            container.trackingSync.sync(SyncReason.APP_OPENED)
        }
    }
}
