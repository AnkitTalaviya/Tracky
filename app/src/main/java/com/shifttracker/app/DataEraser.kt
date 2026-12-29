package com.shifttracker.app

import com.shifttracker.app.data.SettingsStore
import com.shifttracker.app.plans.DriveBackup
import com.shifttracker.app.plans.PlanRepository
import com.shifttracker.app.share.SharedCalendar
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
    private val shared: SharedCalendar,
    private val driveBackup: DriveBackup,
    private val clearFilesAndNotifications: suspend () -> Unit,
) {
    suspend fun eraseEverything() = withContext(NonCancellable) {
        // Tracking goes first, so no geofence or background job is left to bring anything back.
        settings.setAutomaticTracking(false)
        trackingSync.sync(SyncReason.SETTINGS_CHANGED)
        shared.stop()
        shared.stopOwn()
        // Before anything is deleted, so the file in Google Drive keeps what was there.
        driveBackup.stop()
        engine.eraseAll()
        // With no planned shifts left, this cancels the alarm for the next reminder.
        plans.syncReminders()
        settings.clear()
        clearFilesAndNotifications()
    }
}
