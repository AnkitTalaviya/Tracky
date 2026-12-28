package com.shifttracker.app

import com.shifttracker.app.data.SettingsStore
import com.shifttracker.app.plans.PlanRepository
import com.shifttracker.app.tracking.ShiftEngine
import com.shifttracker.app.tracking.SyncReason
import com.shifttracker.app.tracking.TrackingSync
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** Deletes everything the app keeps on the phone. Files exported by the user are out of its reach. */
class DataEraser(
    private val settings: SettingsStore,
    private val trackingSync: TrackingSync,
    private val engine: ShiftEngine,
    private val plans: PlanRepository,
    private val clearFilesAndNotifications: suspend () -> Unit,
) {
    suspend fun eraseEverything() = withContext(NonCancellable) {
        // Tracking goes first, so no geofence or background job is left to bring anything back.
        settings.setAutomaticTracking(false)
        trackingSync.sync(SyncReason.SETTINGS_CHANGED)
        engine.eraseAll()
        // With no planned shifts left, this cancels the alarm for the next reminder.
        plans.syncReminders()
        settings.clear()
        clearFilesAndNotifications()
    }
}
