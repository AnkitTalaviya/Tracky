package com.shifttracker.app.ui.common

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.shifttracker.app.R
import com.shifttracker.app.model.TrackingBlocker

fun appSettingsIntent(context: Context) = Intent(
    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
    Uri.fromParts("package", context.packageName, null),
)

/** Some phones lack some settings pages. Fall back to the main one instead of crashing. */
fun Context.openSafely(intent: Intent) {
    try {
        startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        startActivity(Intent(Settings.ACTION_SETTINGS))
    }
}

@Composable
fun blockerText(blocker: TrackingBlocker): String = stringResource(
    when (blocker) {
        TrackingBlocker.PLAY_SERVICES -> R.string.blocked_play_services
        TrackingBlocker.LOCATION_PERMISSION -> R.string.blocked_permission
        TrackingBlocker.PRECISE_LOCATION -> R.string.blocked_precise
        TrackingBlocker.BACKGROUND_LOCATION -> R.string.blocked_background
        TrackingBlocker.LOCATION_OFF -> R.string.blocked_location_off
        TrackingBlocker.REGISTRATION_FAILED -> R.string.blocked_failed
    },
)

class PermissionRequest(
    /** Android no longer shows its dialog, so the button leads to the app's settings instead. */
    val opensSettings: Boolean,
    val launch: () -> Unit,
)

/** Requests [permissions]. The caller explains why before calling [PermissionRequest.launch]. */
@Composable
fun rememberPermissionRequest(
    vararg permissions: String,
    onAnswer: () -> Unit = {},
): PermissionRequest {
    val context = LocalContext.current
    val activity = LocalActivity.current
    var refusedForGood by rememberSaveable { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        refusedForGood = activity != null && permissions.any { activity.refusesToAsk(it) }
        onAnswer()
    }
    return PermissionRequest(refusedForGood) {
        if (refusedForGood) {
            context.openSafely(appSettingsIntent(context))
        } else {
            launcher.launch(arrayOf(*permissions))
        }
    }
}

private fun Activity.refusesToAsk(permission: String): Boolean =
    ContextCompat.checkSelfPermission(this, permission) != PackageManager.PERMISSION_GRANTED &&
        !ActivityCompat.shouldShowRequestPermissionRationale(this, permission)
