package com.shifttracker.app.tracking

import android.Manifest
import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.app.ApplicationStartInfo
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import androidx.core.location.LocationManagerCompat
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.shifttracker.app.model.TrackingBlocker
import java.time.Instant

enum class LocationAccess {
    NONE,

    /** Android only reveals an area of about 3 km², which is useless for a 150 m circle. */
    APPROXIMATE,
    PRECISE,
}

/** What the phone currently allows. Read fresh, because the user can change any of it at any time. */
data class DeviceReadiness(
    val locationAccess: LocationAccess,
    val backgroundLocation: Boolean,
    val notificationsAllowed: Boolean,
    val locationEnabled: Boolean,
    val playServicesAvailable: Boolean,
    /** The user or the system limited this app's battery use, which can hold back events. */
    val backgroundRestricted: Boolean,
) {
    /** The first thing that keeps geofences from working, or null when all is well. */
    val blocker: TrackingBlocker?
        get() = when {
            !playServicesAvailable -> TrackingBlocker.PLAY_SERVICES
            locationAccess == LocationAccess.NONE -> TrackingBlocker.LOCATION_PERMISSION
            locationAccess == LocationAccess.APPROXIMATE -> TrackingBlocker.PRECISE_LOCATION
            !backgroundLocation -> TrackingBlocker.BACKGROUND_LOCATION
            !locationEnabled -> TrackingBlocker.LOCATION_OFF
            else -> null
        }
}

/** Permissions, system settings, and signs that Android has forgotten our geofences. */
interface DeviceState {
    fun read(): DeviceReadiness

    /**
     * Changes whenever Play services has forgotten our geofences: after a reboot and after an app
     * update. Comparing it with the value from the last registration reveals either.
     */
    fun registrationEpoch(): String

    /** Force-stopping the app also removes its geofences, and nothing tells us when it happens. */
    fun wasForceStoppedSince(time: Instant): Boolean
}

class AndroidDeviceState(private val context: Context) : DeviceState {

    override fun read(): DeviceReadiness {
        val access = when {
            isGranted(Manifest.permission.ACCESS_FINE_LOCATION) -> LocationAccess.PRECISE
            isGranted(Manifest.permission.ACCESS_COARSE_LOCATION) -> LocationAccess.APPROXIMATE
            else -> LocationAccess.NONE
        }
        return DeviceReadiness(
            locationAccess = access,
            // Before Android 10, location access always covered the background too.
            backgroundLocation =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    isGranted(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                } else {
                    access != LocationAccess.NONE
                },
            notificationsAllowed = NotificationManagerCompat.from(context).areNotificationsEnabled(),
            locationEnabled = context.getSystemService<LocationManager>()
                ?.let(LocationManagerCompat::isLocationEnabled) ?: false,
            playServicesAvailable = GoogleApiAvailability.getInstance()
                .isGooglePlayServicesAvailable(context) == ConnectionResult.SUCCESS,
            backgroundRestricted = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
                context.getSystemService<ActivityManager>()?.isBackgroundRestricted == true,
        )
    }

    override fun registrationEpoch(): String {
        val bootCount =
            Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0)
        val updatedAt = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
        return "$bootCount/$updatedAt"
    }

    override fun wasForceStoppedSince(time: Instant): Boolean {
        val activityManager = context.getSystemService<ActivityManager>() ?: return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            return activityManager.getHistoricalProcessStartReasons(RECORDS)
                .any { it.wasForceStopped() && launchedAfter(it, time) }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // Also true after swiping the app away. Registering once too often does no harm.
            return activityManager.getHistoricalProcessExitReasons(null, 0, RECORDS).any {
                it.reason == ApplicationExitInfo.REASON_USER_REQUESTED &&
                    it.timestamp > time.toEpochMilli()
            }
        }
        return false
    }

    @RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
    private fun launchedAfter(start: ApplicationStartInfo, time: Instant): Boolean {
        val launchedNanos = start.startupTimestamps[ApplicationStartInfo.START_TIMESTAMP_LAUNCH]
            ?: return true
        val ageMillis = (SystemClock.elapsedRealtimeNanos() - launchedNanos) / NANOS_PER_MILLI
        return Instant.now().minusMillis(ageMillis) > time
    }

    private fun isGranted(permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    private companion object {
        const val RECORDS = 5
        const val NANOS_PER_MILLI = 1_000_000L
    }
}
