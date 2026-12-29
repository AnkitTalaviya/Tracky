package com.shifttracker.app.tracking

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.location.Location
import android.os.SystemClock
import android.util.Log
import androidx.core.content.getSystemService
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingEvent
import com.shifttracker.app.AppContainer
import com.shifttracker.app.container
import com.shifttracker.app.model.GeofenceEvent
import com.shifttracker.app.model.Transition
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import java.time.temporal.ChronoUnit

private const val TAG = "ShiftTracker"

/** Android gives a receiver about ten seconds. Stay below that and let a job finish the rest. */
private const val RECEIVER_TIMEOUT_MILLIS = 8_000L

/**
 * Runs [work] after onReceive has returned. Android keeps the process alive until it is done or the
 * time is up. Slow work is not cancelled then, because that would lose an arrival or departure.
 */
internal fun BroadcastReceiver.runInBackground(
    context: Context,
    work: suspend (AppContainer) -> Unit,
) {
    val container = context.container
    val result = goAsync()
    container.scope.launch {
        val job = launch {
            try {
                work(container)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Background work failed", e)
            }
        }
        try {
            val finished = withTimeoutOrNull(RECEIVER_TIMEOUT_MILLIS) {
                job.join()
                true
            }
            if (finished == null) container.jobs.retrySoon()
        } finally {
            result.finish()
        }
    }
}

/** Android noticed that the phone entered or left a workplace. Never opens the app. */
class GeofenceEventReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val event = GeofencingEvent.fromIntent(intent) ?: return
        if (event.hasError()) {
            // Usually GEOFENCE_NOT_AVAILABLE: location was turned off and all geofences are gone.
            runInBackground(context) { it.trackingSync.sync(SyncReason.GEOFENCES_LOST) }
            return
        }
        val transition = when (event.geofenceTransition) {
            Geofence.GEOFENCE_TRANSITION_ENTER -> Transition.ARRIVED
            Geofence.GEOFENCE_TRANSITION_EXIT -> Transition.LEFT
            else -> return
        }
        val receivedAt = Instant.now().truncatedTo(ChronoUnit.MILLIS)
        val detectedAt = event.triggeringLocation?.let { receivedAt.minusMillis(ageMillis(it)) }
            ?: receivedAt
        val events = event.triggeringGeofences.orEmpty()
            .mapNotNull { PlayGeofences.workplaceId(it.requestId) }
            .map { GeofenceEvent(it, transition, detectedAt, receivedAt) }
        // The location itself is used for its age only. It is never stored.
        runInBackground(context) { it.engine.onGeofenceEvents(events) }
    }

    /** Measured with the monotonic clock, so a wrong or changed wall clock does not matter. */
    private fun ageMillis(location: Location): Long =
        ((SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos) / 1_000_000)
            .coerceAtLeast(0)
}

/** A grace period ran out, or a shift has been running for suspiciously long. */
class WakeUpReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        runInBackground(context) { it.engine.processDue() }
    }
}

/** Events after which Android has forgotten the app's geofences, alarms, or both. */
class SystemEventReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val reason = when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED -> SyncReason.DEVICE_RESTARTED
            Intent.ACTION_MY_PACKAGE_REPLACED -> SyncReason.APP_UPDATED
            Intent.ACTION_PACKAGE_DATA_CLEARED ->
                if (intent.data?.schemeSpecificPart == PLAY_SERVICES) SyncReason.GEOFENCES_LOST
                else return

            else -> return
        }
        runInBackground(context) { container ->
            if (reason != SyncReason.GEOFENCES_LOST) container.engine.onDeviceRestarted()
            container.plans.syncReminders()
            container.trackingSync.sync(reason)
        }
    }

    private companion object {
        const val PLAY_SERVICES = "com.google.android.gms"
    }
}

/**
 * An inexact alarm that also fires while the phone is dozing. It needs no special permission, and
 * being some minutes late is harmless: a shift ends at the time of leaving, not when this goes off.
 */
class AlarmManagerWakeUp(private val context: Context) : WakeUpAlarm {

    override fun set(at: Instant?) {
        val alarmManager = context.getSystemService<AlarmManager>() ?: return
        val intent = PendingIntent.getBroadcast(
            context,
            0,
            Intent(context, WakeUpReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        if (at == null) {
            alarmManager.cancel(intent)
        } else {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toEpochMilli(), intent)
        }
    }
}
