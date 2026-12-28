package com.shifttracker.app.ui.setup

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.google.android.gms.location.GeofenceStatusCodes
import com.shifttracker.app.AppContainer
import com.shifttracker.app.R
import com.shifttracker.app.model.TrackingBlocker
import com.shifttracker.app.tracking.LocationAccess
import com.shifttracker.app.tracking.SyncReason
import com.shifttracker.app.ui.Screen
import com.shifttracker.app.ui.common.CardAction
import com.shifttracker.app.ui.common.ColumnPage
import com.shifttracker.app.ui.common.NoticeCard
import com.shifttracker.app.ui.common.NoticeTone
import com.shifttracker.app.ui.common.PlainCard
import com.shifttracker.app.ui.common.appViewModel
import com.shifttracker.app.ui.common.openSafely
import com.shifttracker.app.ui.common.rememberPermissionRequest
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class TrackingSetupViewModel(private val app: AppContainer) : ViewModel() {
    val status = app.trackingStatus.status
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun turnOn() {
        app.scope.launch {
            app.settings.setAutomaticTracking(true)
            app.trackingSync.sync(SyncReason.USER_REQUEST)
        }
    }
}

/**
 * Leads through what automatic tracking needs, one permission at a time. Android wants background
 * location to be requested on its own, after the normal location permission.
 */
@Composable
fun TrackingSetupScreen(
    open: (Screen) -> Unit,
    onClose: () -> Unit,
    viewModel: TrackingSetupViewModel = appViewModel(::TrackingSetupViewModel),
) {
    val current by viewModel.status.collectAsStateWithLifecycle()
    val context = LocalContext.current
    ColumnPage(stringResource(R.string.setup_title), onBack = onClose) {
        val status = current ?: return@ColumnPage
        val readiness = status.readiness
        val hasLocation = readiness.locationAccess == LocationAccess.PRECISE
        val hasPermissions = hasLocation && readiness.backgroundLocation

        Text(stringResource(R.string.setup_intro), style = MaterialTheme.typography.bodyLarge)
        if (!readiness.playServicesAvailable) {
            NoticeCard(
                title = stringResource(R.string.play_services_missing),
                text = stringResource(R.string.blocked_play_services) + " " +
                    stringResource(R.string.use_manual_controls),
                tone = NoticeTone.PROBLEM,
                icon = R.drawable.ic_error,
            )
            return@ColumnPage
        }

        LocationStep(readiness.locationAccess, onClose)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            BackgroundStep(isReady = hasLocation, isDone = hasPermissions, onClose)
        }
        Step(
            title = stringResource(R.string.setup_location_on),
            text = stringResource(R.string.setup_location_on_text),
            isDone = readiness.locationEnabled,
            isCurrent = hasPermissions && !readiness.locationEnabled,
            action = CardAction(stringResource(R.string.open_settings)) {
                context.openSafely(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
            },
        )
        NotificationStep(isReady = hasPermissions, isDone = readiness.notificationsAllowed)

        when {
            !hasPermissions -> Unit
            !status.enabled -> Button(
                viewModel::turnOn,
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp),
            ) { Text(stringResource(R.string.turn_on_tracking)) }

            // With GPS alone, Play services refuses to watch places. That is up to one setting.
            status.blocker == TrackingBlocker.REGISTRATION_FAILED &&
                status.errorCode == GeofenceStatusCodes.GEOFENCE_NOT_AVAILABLE -> NoticeCard(
                title = stringResource(R.string.accuracy_needed),
                text = stringResource(R.string.accuracy_needed_text),
                tone = NoticeTone.PROBLEM,
                icon = R.drawable.ic_error,
                primary = CardAction(stringResource(R.string.open_settings)) {
                    context.openSafely(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                },
                secondary = CardAction(stringResource(R.string.try_again), viewModel::turnOn),
            )

            status.blocker == TrackingBlocker.REGISTRATION_FAILED -> NoticeCard(
                title = stringResource(R.string.registration_failed),
                text = stringResource(R.string.registration_failed_text, status.errorCode ?: 0),
                tone = NoticeTone.PROBLEM,
                icon = R.drawable.ic_error,
                primary = CardAction(stringResource(R.string.try_again), viewModel::turnOn),
            )

            status.blocker == null -> NoticeCard(
                title = stringResource(R.string.tracking_on),
                text = stringResource(R.string.setup_done_text),
                icon = R.drawable.ic_check_circle,
                primary = CardAction(stringResource(R.string.done), onClose),
                secondary = CardAction(stringResource(R.string.how_it_works)) {
                    open(Screen.HowItWorks)
                },
            )
        }
    }
}

@Composable
private fun LocationStep(access: LocationAccess, onClose: () -> Unit) {
    val request = rememberPermissionRequest(
        Manifest.permission.ACCESS_FINE_LOCATION,
        Manifest.permission.ACCESS_COARSE_LOCATION,
    )
    val isApproximate = access == LocationAccess.APPROXIMATE
    Step(
        title = stringResource(R.string.setup_location),
        text = stringResource(
            when {
                request.opensSettings -> R.string.setup_location_settings
                isApproximate -> R.string.precise_needed_text
                else -> R.string.setup_location_text
            },
        ),
        isDone = access == LocationAccess.PRECISE,
        isCurrent = access != LocationAccess.PRECISE,
        action = CardAction(
            stringResource(if (request.opensSettings) R.string.open_settings else R.string.go_on),
            request.launch,
        ),
        onRefuse = onClose,
    )
}

/** From Android 11 on, the request opens a settings page, so say what to choose there. */
@SuppressLint("InlinedApi")
@Composable
private fun BackgroundStep(isReady: Boolean, isDone: Boolean, onClose: () -> Unit) {
    val context = LocalContext.current
    val request = rememberPermissionRequest(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
    val option = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        context.packageManager.backgroundPermissionOptionLabel.toString()
    } else {
        stringResource(R.string.allow_all_the_time)
    }
    Step(
        title = stringResource(R.string.setup_background),
        text = stringResource(R.string.setup_background_text, option),
        isDone = isDone,
        isCurrent = isReady && !isDone,
        action = CardAction(
            stringResource(if (request.opensSettings) R.string.open_settings else R.string.go_on),
            request.launch,
        ),
        onRefuse = onClose,
    )
}

@SuppressLint("InlinedApi")
@Composable
private fun NotificationStep(isReady: Boolean, isDone: Boolean) {
    val context = LocalContext.current
    val request = rememberPermissionRequest(Manifest.permission.POST_NOTIFICATIONS)
    val needsSettings =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || request.opensSettings
    Step(
        title = stringResource(R.string.setup_notifications),
        text = stringResource(R.string.setup_notifications_text),
        isDone = isDone,
        isCurrent = isReady && !isDone,
        action = CardAction(
            stringResource(if (needsSettings) R.string.open_settings else R.string.go_on),
        ) {
            if (needsSettings) {
                context.openSafely(
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
                )
            } else {
                request.launch()
            }
        },
    )
}

/** Explains itself while it is the current step and folds up to one line otherwise. */
@Composable
private fun Step(
    title: String,
    text: String,
    isDone: Boolean,
    isCurrent: Boolean,
    action: CardAction,
    onRefuse: (() -> Unit)? = null,
) {
    PlainCard {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Icon(
                painterResource(if (isDone) R.drawable.ic_check_circle else R.drawable.ic_pending),
                stringResource(if (isDone) R.string.step_done else R.string.step_open),
                tint = if (isDone) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            Column(Modifier.weight(1f), Arrangement.spacedBy(8.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                if (isCurrent) {
                    Text(text, style = MaterialTheme.typography.bodyMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(action.onClick) { Text(action.label) }
                        onRefuse?.let {
                            TextButton(it) { Text(stringResource(R.string.action_not_now)) }
                        }
                    }
                }
            }
        }
    }
}
