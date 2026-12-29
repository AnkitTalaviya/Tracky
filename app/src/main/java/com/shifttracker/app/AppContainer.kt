package com.shifttracker.app

import android.content.Context
import com.shifttracker.app.data.AppDatabase
import com.shifttracker.app.data.SettingsStore
import com.shifttracker.app.export.ShiftExporter
import com.shifttracker.app.notifications.AppNotifications
import com.shifttracker.app.pay.DayOffRepository
import com.shifttracker.app.pay.PayRepository
import com.shifttracker.app.plans.AndroidReminderAlarm
import com.shifttracker.app.plans.DriveBackup
import com.shifttracker.app.plans.PlanRepository
import com.shifttracker.app.plans.PlanTransfer
import com.shifttracker.app.share.SharedCalendar
import com.shifttracker.app.tracking.AlarmManagerWakeUp
import com.shifttracker.app.tracking.AndroidDeviceState
import com.shifttracker.app.tracking.CurrentLocation
import com.shifttracker.app.tracking.MapCache
import com.shifttracker.app.tracking.PlaceSearch
import com.shifttracker.app.tracking.PlayGeofences
import com.shifttracker.app.tracking.ShiftEngine
import com.shifttracker.app.tracking.SyncReason
import com.shifttracker.app.tracking.TrackingStatusSource
import com.shifttracker.app.tracking.TrackingSync
import com.shifttracker.app.tracking.WorkManagerJobs
import com.shifttracker.app.tracking.WorkplaceRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first

/**
 * Builds the app's long-lived objects and wires them together.
 *
 * There is one per process. The screens, receivers and background jobs all share it, so they also
 * share the lock in [ShiftEngine].
 */
class AppContainer(context: Context) {

    /** For work that has to outlive a screen or a receiver. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Set by the activity. Problems are shown on screen instead of in a notification then. */
    @Volatile
    var isAppVisible = false

    val database: AppDatabase by lazy { AppDatabase.open(context) }
    val settings = SettingsStore(context)
    val notifications = AppNotifications(context)
    val jobs = WorkManagerJobs(context)
    private val device = AndroidDeviceState(context)

    val engine: ShiftEngine by lazy {
        ShiftEngine(
            database = database,
            currentSettings = settings::currentSettings,
            notifier = notifications,
            alarm = AlarmManagerWakeUp(context),
        )
    }

    val trackingSync: TrackingSync by lazy {
        TrackingSync(
            database = database,
            store = settings,
            device = device,
            geofences = PlayGeofences(context),
            engine = engine,
            jobs = jobs,
            notifier = notifications,
            isAppVisible = { isAppVisible },
        )
    }

    val trackingStatus: TrackingStatusSource by lazy {
        TrackingStatusSource(database, settings, device)
    }

    val workplaces: WorkplaceRepository by lazy {
        WorkplaceRepository(database, trackingSync) { settings.pay.first().hourlyRate }
    }

    val pay: PayRepository by lazy { PayRepository(database, settings) }

    val reminderAlarm = AndroidReminderAlarm(context)

    val plans: PlanRepository by lazy { PlanRepository(database, reminderAlarm, notifications) }

    val daysOff: DayOffRepository by lazy { DayOffRepository(database, plans) }

    val planTransfer: PlanTransfer by lazy {
        PlanTransfer(database, settings, pay, context.contentResolver, afterImport = {
            trackingSync.sync(SyncReason.WORKPLACES_CHANGED)
            plans.syncReminders()
        })
    }

    val driveBackup: DriveBackup by lazy { DriveBackup(context, settings, planTransfer) }

    val currentLocation = CurrentLocation(context, device)

    val placeSearch = PlaceSearch(context)

    private val mapCache = MapCache(context)

    val exporter: ShiftExporter by lazy { ShiftExporter(context, database, pay, planTransfer) }

    val shared: SharedCalendar by lazy { SharedCalendar(context, database, settings) }

    val eraser: DataEraser by lazy {
        DataEraser(settings, trackingSync, engine, plans, shared, driveBackup, clearFilesAndNotifications = {
            exporter.deleteSharedFiles()
            notifications.clearAll()
            mapCache.clear()
        })
    }
}
