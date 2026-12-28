package com.shifttracker.app.tracking

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Status
import com.google.common.truth.Truth.assertThat
import com.shifttracker.app.data.SettingsStore
import com.shifttracker.app.model.TrackingBlocker
import com.shifttracker.app.model.Workplace
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.Instant
import java.util.UUID

/** Registration and recovery, with Play services and the phone's settings replaced by fakes. */
@RunWith(AndroidJUnit4::class)
class TrackingSyncTest {

    private val bed = EngineTestBed()
    private val file = File(
        ApplicationProvider.getApplicationContext<android.content.Context>().cacheDir,
        "${UUID.randomUUID()}.preferences_pb",
    )
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val store = SettingsStore(PreferenceDataStoreFactory.create(scope = scope) { file })

    private val phone = object : DeviceState {
        var readiness = DeviceReadiness(
            locationAccess = LocationAccess.PRECISE,
            backgroundLocation = true,
            notificationsAllowed = true,
            locationEnabled = true,
            playServicesAvailable = true,
            backgroundRestricted = false,
        )
        var epoch = "boot 1"
        var forceStopped = false
        override fun read() = readiness
        override fun registrationEpoch() = epoch
        override fun wasForceStoppedSince(time: Instant) = forceStopped
    }

    private val geofences = object : Geofences {
        val registered = mutableSetOf<Long>()
        var calls = 0
        var error: Int? = null
        override suspend fun add(workplaces: List<Workplace>) {
            error?.let { throw ApiException(Status(it)) }
            calls++
            registered += workplaces.map { it.id }
        }

        override suspend fun remove(workplaceIds: List<Long>) {
            registered -= workplaceIds.toSet()
        }
    }

    private val jobs = object : TrackingJobs {
        val active = mutableSetOf<String>()
        override fun keepHealthChecks() { active += "health" }
        override fun startRecovery() { active += "recovery" }
        override fun retrySoon() { active += "retry" }
        override fun stopRecovery() { active -= setOf("recovery", "retry") }
        override fun cancelAll() = active.clear()
    }

    private val problems = mutableListOf<TrackingBlocker>()
    private var visible = false
    private val sync = TrackingSync(
        database = bed.database,
        store = store,
        device = phone,
        geofences = geofences,
        engine = bed.engine,
        jobs = jobs,
        notifier = object : TrackingNotifier {
            override fun trackingInterrupted(blocker: TrackingBlocker) { problems += blocker }
            override fun trackingRestored() = Unit
        },
        isAppVisible = { visible },
    )

    @After
    fun tearDown() {
        bed.close()
        scope.cancel()
        file.delete()
    }

    private fun scenario(block: suspend () -> Unit) = runBlocking {
        store.setAutomaticTracking(true)
        block()
    }

    private suspend fun addPlace(name: String = "Office"): Long =
        bed.database.workplaces().insert(Workplace(name = name, latitude = 52.5, longitude = 13.4))

    @Test
    fun registers_once_and_then_leaves_working_geofences_alone() = scenario {
        val office = addPlace()

        assertThat(sync.sync(SyncReason.WORKPLACES_CHANGED)).isEqualTo(SyncResult.WATCHING)
        sync.sync(SyncReason.APP_OPENED)
        sync.sync(SyncReason.HEALTH_CHECK)

        assertThat(geofences.registered).containsExactly(office)
        assertThat(geofences.calls).isEqualTo(1)
        assertThat(jobs.active).containsExactly("health")
    }

    @Test
    fun registers_again_after_a_restart_an_update_or_a_force_stop() = scenario {
        addPlace()
        sync.sync(SyncReason.WORKPLACES_CHANGED)

        sync.sync(SyncReason.DEVICE_RESTARTED)
        assertThat(geofences.calls).isEqualTo(2)
        phone.epoch = "boot 2"
        sync.sync(SyncReason.APP_OPENED)
        assertThat(geofences.calls).isEqualTo(3)
        phone.forceStopped = true
        sync.sync(SyncReason.APP_OPENED)
        assertThat(geofences.calls).isEqualTo(4)
    }

    @Test
    fun a_moved_workplace_is_registered_again_and_a_disabled_one_removed() = scenario {
        val office = addPlace()
        val depot = addPlace("Depot")
        sync.sync(SyncReason.WORKPLACES_CHANGED)
        val dao = bed.database.workplaces()

        dao.update(checkNotNull(dao.get(office)).copy(radiusMeters = 300))
        dao.update(checkNotNull(dao.get(depot)).copy(enabled = false))
        sync.sync(SyncReason.WORKPLACES_CHANGED)

        assertThat(geofences.registered).containsExactly(office)
        assertThat(geofences.calls).isEqualTo(2)
    }

    @Test
    fun location_off_is_announced_once_and_recovers_by_itself() = scenario {
        addPlace()
        sync.sync(SyncReason.WORKPLACES_CHANGED)

        phone.readiness = phone.readiness.copy(locationEnabled = false)
        assertThat(sync.sync(SyncReason.GEOFENCES_LOST)).isEqualTo(SyncResult.BLOCKED)
        sync.sync(SyncReason.HEALTH_CHECK)
        assertThat(problems).containsExactly(TrackingBlocker.LOCATION_OFF)
        assertThat(jobs.active).contains("recovery")

        phone.readiness = phone.readiness.copy(locationEnabled = true)
        assertThat(sync.sync(SyncReason.HEALTH_CHECK)).isEqualTo(SyncResult.WATCHING)
        assertThat(geofences.calls).isEqualTo(2)
        assertThat(jobs.active).containsExactly("health")
    }

    @Test
    fun a_problem_is_not_announced_while_the_app_is_open() = scenario {
        addPlace()
        visible = true
        phone.readiness = phone.readiness.copy(backgroundLocation = false)

        sync.sync(SyncReason.APP_OPENED)
        assertThat(problems).isEmpty()

        visible = false
        sync.sync(SyncReason.HEALTH_CHECK)
        assertThat(problems).containsExactly(TrackingBlocker.BACKGROUND_LOCATION)
    }

    @Test
    fun a_failed_registration_is_retried() = scenario {
        addPlace()
        geofences.error = 1000

        assertThat(sync.sync(SyncReason.WORKPLACES_CHANGED)).isEqualTo(SyncResult.FAILED)
        assertThat(store.currentRegistration().errorCode).isEqualTo(1000)
        assertThat(jobs.active).contains("retry")

        geofences.error = null
        assertThat(sync.sync(SyncReason.HEALTH_CHECK)).isEqualTo(SyncResult.WATCHING)
        assertThat(store.currentRegistration().errorCode).isNull()
    }

    @Test
    fun turning_tracking_off_removes_everything() = scenario {
        addPlace()
        sync.sync(SyncReason.WORKPLACES_CHANGED)

        store.setAutomaticTracking(false)
        assertThat(sync.sync(SyncReason.SETTINGS_CHANGED)).isEqualTo(SyncResult.OFF)

        assertThat(geofences.registered).isEmpty()
        assertThat(jobs.active).isEmpty()
    }
}
