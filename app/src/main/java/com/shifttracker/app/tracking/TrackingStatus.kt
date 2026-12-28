package com.shifttracker.app.tracking

import com.shifttracker.app.data.AppDatabase
import com.shifttracker.app.data.SettingsStore
import com.shifttracker.app.model.Presence
import com.shifttracker.app.model.TrackingBlocker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.withContext

/** Whether automatic tracking is doing its job right now, and if not, why. */
data class TrackingStatus(
    val enabled: Boolean,
    val readiness: DeviceReadiness,
    /** Play services error code when registering failed. Shown to help with troubleshooting. */
    val errorCode: Int?,
    /** Workplaces whose geofence is registered at the moment. */
    val watched: Set<Long>,
    val presence: Map<Long, Presence>,
) {
    /** What has to be fixed. Null while tracking is off or working. */
    val blocker: TrackingBlocker?
        get() = when {
            !enabled -> null
            readiness.blocker != null -> readiness.blocker
            errorCode != null -> TrackingBlocker.REGISTRATION_FAILED
            else -> null
        }
}

class TrackingStatusSource(
    database: AppDatabase,
    store: SettingsStore,
    private val device: DeviceState,
) {
    private val readiness = MutableStateFlow<DeviceReadiness?>(null)

    val status: Flow<TrackingStatus> = combine(
        store.settings,
        store.registration,
        database.tracking().observeMonitoring(),
        readiness.filterNotNull(),
    ) { settings, registration, monitoring, ready ->
        TrackingStatus(
            enabled = settings.automaticTracking,
            readiness = ready,
            errorCode = registration.errorCode,
            watched = monitoring.filter { it.registeredSignature != null }
                .mapTo(mutableSetOf()) { it.workplaceId },
            presence = monitoring.associate { it.workplaceId to it.presence },
        )
    }.distinctUntilChanged()

    /** Permissions and system settings do not announce changes, so look again when it matters. */
    suspend fun refresh() {
        readiness.value = withContext(Dispatchers.Default) { device.read() }
    }
}
