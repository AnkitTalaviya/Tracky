package com.shifttracker.app.tracking

import com.google.android.gms.common.api.ApiException
import com.shifttracker.app.data.AppDatabase
import com.shifttracker.app.data.RegistrationInfo
import com.shifttracker.app.data.SettingsStore
import com.shifttracker.app.model.LogKind
import com.shifttracker.app.model.TrackingBlocker
import com.shifttracker.app.model.TrackingLogEntry
import com.shifttracker.app.model.Workplace
import com.shifttracker.app.model.WorkplaceMonitoring
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Clock
import java.time.Duration
import java.time.Instant

/** Why the registered geofences are being compared with what they should be. */
enum class SyncReason(
    /** Android has certainly forgotten the geofences, whatever our own records say. */
    val geofencesAreGone: Boolean,
) {
    APP_OPENED(false),
    WORKPLACES_CHANGED(false),
    SETTINGS_CHANGED(false),
    HEALTH_CHECK(false),
    DEVICE_RESTARTED(true),
    APP_UPDATED(true),
    GEOFENCES_LOST(true),
    USER_REQUEST(true),
}

enum class SyncResult { OFF, WATCHING, BLOCKED, FAILED }

/** Tells the user that automatic tracking stopped working, or that it is fine again. */
interface TrackingNotifier {
    fun trackingInterrupted(blocker: TrackingBlocker)

    fun trackingRestored()
}

/** Background work that keeps tracking alive without the user opening the app. */
interface TrackingJobs {
    /** A rare check-up while automatic tracking is on. */
    fun keepHealthChecks()

    /** Looks every half hour whether location is available again. */
    fun startRecovery()

    /** Tries again within minutes, then less and less often. */
    fun retrySoon()

    fun stopRecovery()

    fun cancelAll()
}

/**
 * Keeps the geofences registered with Android in line with the workplaces.
 *
 * Android forgets geofences on a reboot, an app update, a force stop, when location is turned off
 * and when Play services loses its data. Each of those leads back here. Geofences that are already
 * in place are left alone, because every registration makes Android report the current state again.
 */
class TrackingSync(
    private val database: AppDatabase,
    private val store: SettingsStore,
    private val device: DeviceState,
    private val geofences: Geofences,
    private val engine: ShiftEngine,
    private val jobs: TrackingJobs,
    private val notifier: TrackingNotifier,
    /** While the app is on screen, the Home screen shows problems and a notification would be noise. */
    private val isAppVisible: () -> Boolean,
    private val clock: Clock = Clock.systemUTC(),
) {
    private val tracking = database.tracking()
    private val lock = Mutex()

    suspend fun sync(reason: SyncReason): SyncResult = lock.withLock {
        if (!store.currentSettings().automaticTracking) {
            standDown()
            return@withLock SyncResult.OFF
        }
        jobs.keepHealthChecks()
        tracking.deleteLogBefore(clock.instant().minus(LOG_RETENTION))
        device.read().blocker?.let { return@withLock blocked(it) }
        try {
            register(reason)
            SyncResult.WATCHING
        } catch (e: ApiException) {
            failed(e.statusCode)
        } catch (_: SecurityException) {
            // The permission was withdrawn between the check and the call.
            blocked(device.read().blocker ?: TrackingBlocker.LOCATION_PERMISSION)
        }
    }

    /** Stops watching a workplace that is about to be deleted. */
    suspend fun forget(workplaceId: Long): Unit = lock.withLock {
        engine.stopWatching(listOf(workplaceId))
        removeQuietly(listOf(workplaceId))
    }

    private suspend fun register(reason: SyncReason) {
        val now = clock.instant()
        val registration = store.currentRegistration()
        val epoch = device.registrationEpoch()
        val lastTime = registration.registeredAt
        val gone = reason.geofencesAreGone ||
            registration.epoch != epoch ||
            lastTime == null ||
            device.wasForceStoppedSince(lastTime) ||
            (reason == SyncReason.HEALTH_CHECK && isStale(lastTime, now))

        val wanted = database.workplaces().all().filter { it.enabled }.take(Workplace.MAX_WATCHED)
        tracking.addMonitoringIfMissing(wanted.map { WorkplaceMonitoring(it.id) })
        val signatures =
            tracking.allMonitoring().associate { it.workplaceId to it.registeredSignature }
        val wasWatching = signatures.values.any { it != null }

        val wantedIds = wanted.mapTo(mutableSetOf()) { it.id }
        val unwanted = signatures.filter { (id, signature) -> signature != null && id !in wantedIds }
            .keys.toList()
        if (unwanted.isNotEmpty()) {
            engine.stopWatching(unwanted)
            tracking.expectFirstReport(unwanted)
            geofences.remove(unwanted)
        }

        val missing = wanted.filter { gone || signatures[it.id] != it.geofenceSignature }
        if (missing.isNotEmpty()) {
            // Noted before registering, because the first report may come in before add() returns.
            tracking.expectFirstReport(missing.map { it.id })
            geofences.add(missing)
            missing.forEach { tracking.markRegistered(it.id, it.geofenceSignature) }
            if (!wasWatching || reason.geofencesAreGone) log(LogKind.WATCHING_STARTED)
        }

        store.updateRegistration {
            RegistrationInfo(epoch = epoch, registeredAt = if (gone) now else lastTime)
        }
        notifier.trackingRestored()
        // Last, because this may cancel the very job that got us here.
        jobs.stopRecovery()
    }

    private suspend fun blocked(blocker: TrackingBlocker): SyncResult {
        interrupted(blocker)
        // Everything else needs the user, who comes back through the app.
        if (blocker == TrackingBlocker.LOCATION_OFF || blocker == TrackingBlocker.PLAY_SERVICES) {
            jobs.startRecovery()
        }
        return SyncResult.BLOCKED
    }

    private suspend fun failed(statusCode: Int): SyncResult {
        interrupted(TrackingBlocker.REGISTRATION_FAILED)
        store.updateRegistration { it.copy(errorCode = statusCode) }
        jobs.retrySoon()
        return SyncResult.FAILED
    }

    private suspend fun interrupted(blocker: TrackingBlocker) {
        val wasWatching = tracking.allMonitoring().any { it.registeredSignature != null }
        tracking.markAllUnregistered()
        if (wasWatching) log(LogKind.WATCHING_INTERRUPTED, blocker.name)

        val alreadyAnnounced = store.currentRegistration().announcedBlocker == blocker
        if (!alreadyAnnounced && !isAppVisible()) {
            notifier.trackingInterrupted(blocker)
            store.updateRegistration { it.copy(announcedBlocker = blocker) }
        }
    }

    private suspend fun standDown() {
        val monitoring = tracking.allMonitoring()
        engine.stopWatching(monitoring.map { it.workplaceId })
        val registered = monitoring.filter { it.registeredSignature != null }
        if (registered.isNotEmpty()) removeQuietly(registered.map { it.workplaceId })
        tracking.markAllUnregistered()
        store.updateRegistration { RegistrationInfo() }
        notifier.trackingRestored()
        jobs.cancelAll()
    }

    private suspend fun removeQuietly(workplaceIds: List<Long>) {
        try {
            geofences.remove(workplaceIds)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Without Play services or permission there is nothing left to remove. A stray event
            // would be ignored, because the engine checks the workplace and the settings first.
        }
    }

    private suspend fun log(kind: LogKind, detail: String? = null) {
        val now = clock.instant()
        tracking.addLog(
            TrackingLogEntry(kind = kind, detectedAt = now, receivedAt = now, detail = detail),
        )
    }

    private fun isStale(registeredAt: Instant, now: Instant): Boolean =
        Duration.between(registeredAt, now) > REFRESH_AFTER

    private companion object {
        /** Catches the rare loss nobody reports, without disturbing working geofences daily. */
        val REFRESH_AFTER: Duration = Duration.ofDays(3)
        val LOG_RETENTION: Duration = Duration.ofDays(60)
    }
}
