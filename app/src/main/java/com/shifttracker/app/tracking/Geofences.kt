package com.shifttracker.app.tracking

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.location.LocationServices
import com.shifttracker.app.model.Workplace
import kotlinx.coroutines.tasks.await

/** The set of circles the phone watches for us while the app is closed. */
interface Geofences {
    suspend fun add(workplaces: List<Workplace>)

    suspend fun remove(workplaceIds: List<Long>)
}

/**
 * Google Play services geofencing. Play services shares location fixes between all apps and wakes
 * this one only when a circle is crossed, so the app never polls for a position itself.
 */
class PlayGeofences(private val context: Context) : Geofences {

    private val client by lazy { LocationServices.getGeofencingClient(context) }

    // TrackingSync checks permissions first and handles a SecurityException.
    @SuppressLint("MissingPermission")
    override suspend fun add(workplaces: List<Workplace>) {
        val request = GeofencingRequest.Builder()
            // Report the current state right away, inside or outside. That is how the app notices a
            // departure that happened while the phone was off.
            .setInitialTrigger(
                GeofencingRequest.INITIAL_TRIGGER_ENTER or GeofencingRequest.INITIAL_TRIGGER_EXIT,
            )
            .addGeofences(workplaces.map(::geofence))
            .build()
        client.addGeofences(request, eventIntent()).await()
    }

    override suspend fun remove(workplaceIds: List<Long>) {
        client.removeGeofences(workplaceIds.map(::requestId)).await()
    }

    private fun geofence(workplace: Workplace): Geofence = Geofence.Builder()
        .setRequestId(requestId(workplace.id))
        .setCircularRegion(
            workplace.latitude,
            workplace.longitude,
            workplace.radiusMeters.toFloat(),
        )
        .setTransitionTypes(
            Geofence.GEOFENCE_TRANSITION_ENTER or Geofence.GEOFENCE_TRANSITION_EXIT,
        )
        .setExpirationDuration(Geofence.NEVER_EXPIRE)
        .setNotificationResponsiveness(RESPONSIVENESS_MILLIS)
        .build()

    private fun eventIntent(): PendingIntent {
        // Play services fills in the event, so the intent has to be mutable from Android 12 on. It
        // names its receiver explicitly, so nothing else can receive it.
        val mutable =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        return PendingIntent.getBroadcast(
            context,
            0,
            Intent(context, GeofenceEventReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or mutable,
        )
    }

    companion object {
        /** Up to a minute of extra delay lets Play services batch its checks and save battery. */
        private const val RESPONSIVENESS_MILLIS = 60_000
        private const val ID_PREFIX = "workplace-"

        fun requestId(workplaceId: Long): String = ID_PREFIX + workplaceId

        fun workplaceId(requestId: String): Long? =
            requestId.removePrefix(ID_PREFIX).toLongOrNull()
    }
}
