package com.shifttracker.app.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.shifttracker.app.model.GeofenceEvent
import com.shifttracker.app.model.Transition
import com.shifttracker.app.tracking.runInBackground
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * Plays a geofence event without moving the phone. Part of debug builds only.
 *
 * `adb shell am broadcast -n com.shifttracker.app/.debug.SimulateGeofenceReceiver --es event arrive`
 *
 * - `event`: `arrive` or `leave`
 * - `--ei minutesAgo 20`: detected earlier than reported
 * - `--el workplace 2`: ID of the workplace, by default the first one
 */
class SimulateGeofenceReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val transition = when (intent.getStringExtra("event")) {
            "arrive" -> Transition.ARRIVED
            "leave" -> Transition.LEFT
            else -> return
        }
        val minutesAgo = intent.getIntExtra("minutesAgo", 0).toLong()
        val chosen = intent.getLongExtra("workplace", 0)
        val receivedAt = Instant.now().truncatedTo(ChronoUnit.MILLIS)
        runInBackground(context) { app ->
            val id = chosen.takeIf { it != 0L }
                ?: app.database.workplaces().all().minOfOrNull { it.id }
                ?: return@runInBackground
            val detectedAt = receivedAt.minus(minutesAgo, ChronoUnit.MINUTES)
            app.engine.onGeofenceEvents(
                listOf(GeofenceEvent(id, transition, detectedAt, receivedAt)),
            )
        }
    }
}
