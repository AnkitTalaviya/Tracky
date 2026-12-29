package com.shifttracker.app.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.shifttracker.app.AppContainer
import com.shifttracker.app.domain.Occurrence
import com.shifttracker.app.domain.BackupInfo
import com.shifttracker.app.domain.PayRates
import com.shifttracker.app.domain.Plans
import com.shifttracker.app.domain.ScheduleCalendar
import com.shifttracker.app.domain.ShiftHistory
import com.shifttracker.app.domain.WeekSection
import com.shifttracker.app.model.PendingEnd
import com.shifttracker.app.model.PlannedShift
import com.shifttracker.app.model.Presence
import com.shifttracker.app.model.Schedule
import com.shifttracker.app.model.Shift
import com.shifttracker.app.model.TrackingSettings
import com.shifttracker.app.model.UnansweredVisit
import com.shifttracker.app.model.WaitingArrival
import com.shifttracker.app.model.Workplace
import com.shifttracker.app.tracking.TrackingStatus
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId

data class HomeState(
    val running: Shift?,
    /** The scheduled occurrence the running shift belongs to. */
    val runningSchedule: Occurrence?,
    val nextShift: Occurrence?,
    val workplaces: List<Workplace>,
    val hasSchedules: Boolean,
    /** Where a tap on "Clock in" would start, unless the user picks another place. */
    val suggestedWorkplaceId: Long?,
    val pendingEnd: PendingEnd?,
    val settings: TrackingSettings,
    val arrivals: List<Pair<Workplace, WaitingArrival>>,
    /** Long stays the user left without answering. */
    val visits: List<Pair<Workplace, UnansweredVisit>>,
    /** End of the latest finished shift. The next one is not offered to start before it. */
    val previousEnd: Instant?,
    val tracking: TrackingStatus,
    /** Planned shifts that are over without anything having been recorded. */
    val unanswered: List<PlannedShift>,
    val rates: PayRates,
    /** Recent shifts; the screen adds them up for the current week. */
    val shifts: List<Shift>,
    val isBackupDue: Boolean,
) {
    fun workplace(id: Long?): Workplace? = workplaces.firstOrNull { it.id == id }
}

class HomeViewModel(private val app: AppContainer) : ViewModel() {

    private val engine = app.engine

    private val everyMinute = flow {
        while (true) {
            emit(Instant.now())
            delay(60_000)
        }
    }

    private class Records(
        val shifts: List<Shift>,
        val workplaces: List<Workplace>,
        val schedules: List<Schedule>,
        val pendingEnd: PendingEnd?,
        val arrivals: List<WaitingArrival>,
    )

    private class Extras(
        val planned: List<PlannedShift>,
        val rates: PayRates,
        val visits: List<UnansweredVisit>,
        val backup: BackupInfo,
    )

    private val extras = combine(
        app.plans.all,
        app.pay.rates,
        app.database.tracking().observeAskedVisits(),
        app.settings.backup,
        ::Extras,
    )

    private val records = combine(
        app.database.shifts().observeAll(),
        app.workplaces.all,
        app.workplaces.allSchedules,
        app.database.tracking().observePendingEnd(),
        app.database.tracking().observeArrivals(),
        ::Records,
    )

    val state: StateFlow<HomeState?> = combine(
        records,
        app.trackingStatus.status,
        app.settings.settings,
        everyMinute,
        extras,
    ) { records, tracking, settings, now, extras ->
        buildState(
            records,
            extras,
            tracking,
            settings,
            now,
            ZoneId.systemDefault(),
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private fun buildState(
        records: Records,
        extras: Extras,
        tracking: TrackingStatus,
        settings: TrackingSettings,
        now: Instant,
        zone: ZoneId,
    ): HomeState {
        val running = records.shifts.firstOrNull { it.isActive }
        val next = ScheduleCalendar.currentOrNext(records.schedules, now, zone, extras.planned)
        return HomeState(
            running = running,
            runningSchedule = running?.let { shift ->
                val schedules = records.schedules.filter { it.workplaceId == shift.workplaceId }
                ScheduleCalendar.matching(
                    schedules,
                    shift.start.at,
                    shift.zone,
                    extras.planned.filter { it.workplaceId == shift.workplaceId },
                )
            },
            nextShift = next,
            workplaces = records.workplaces,
            hasSchedules = records.schedules.isNotEmpty() || extras.planned.isNotEmpty(),
            suggestedWorkplaceId =
                suggestWorkplace(records.workplaces, tracking.presence, next, records.shifts, now),
            pendingEnd = records.pendingEnd,
            settings = settings,
            arrivals = records.arrivals.mapNotNull { arrival ->
                records.workplaces.firstOrNull { it.id == arrival.workplaceId }
                    ?.let { it to arrival }
            },
            visits = extras.visits.mapNotNull { visit ->
                records.workplaces.firstOrNull { it.id == visit.workplaceId }?.let { it to visit }
            },
            previousEnd = records.shifts.mapNotNull { it.end?.at }.maxOrNull(),
            tracking = tracking,
            unanswered = Plans.overview(extras.planned, records.shifts, now, zone).unanswered,
            rates = extras.rates,
            shifts = records.shifts,
            isBackupDue = extras.backup.isDue(records.shifts, now),
        )
    }

    fun postponeBackup() = run { app.settings.setBackupPostponed(Instant.now()) }

    fun deletePlan(id: Long) = run { app.plans.delete(id) }

    suspend fun clockIn(workplaceId: Long?): Shift? = engine.clockIn(workplaceId)

    suspend fun clockOut(): Shift? = engine.clockOut()

    suspend fun undoClockIn(shift: Shift): Boolean = engine.undoStart(shift.id)

    suspend fun undoClockOut(shift: Shift): Boolean = engine.undoEnd(shift.id)

    fun confirmEnd(shiftId: Long, at: Instant) = run { engine.confirmEnd(shiftId, at) }

    suspend fun endAt(shiftId: Long, time: Instant): Boolean = engine.endAt(shiftId, time) != null

    suspend fun startAt(workplaceId: Long, time: Instant): Boolean =
        engine.startFromArrivalAt(workplaceId, time) != null

    suspend fun recordVisit(visitId: Long, times: Pair<Instant, Instant>? = null): Boolean =
        engine.recordVisit(visitId, times) != null

    fun dismissVisit(visitId: Long) = run { engine.dismissVisit(visitId) }

    fun keepWorking(shiftId: Long) = run { engine.keepWorking(shiftId) }

    fun startFromArrival(workplaceId: Long, at: Instant) =
        run { engine.startFromArrival(workplaceId, at) }

    suspend fun switchToArrival(workplaceId: Long): Boolean =
        engine.switchToArrival(workplaceId) != null

    fun dismissArrival(workplaceId: Long) = run { engine.dismissArrival(workplaceId) }

    private fun run(action: suspend () -> Unit) {
        viewModelScope.launch { action() }
    }
}

/** Where the user most likely wants to clock in. [shifts] come newest first. */
fun suggestWorkplace(
    workplaces: List<Workplace>,
    presence: Map<Long, Presence>,
    next: Occurrence?,
    shifts: List<Shift>,
    now: Instant,
): Long? = workplaces.firstOrNull { presence[it.id] == Presence.INSIDE }?.id
    ?: next?.takeIf { it.acceptsArrivalAt(now) }?.workplaceId
    ?: shifts.firstOrNull { it.workplaceId != null }?.workplaceId
    ?: workplaces.singleOrNull()?.id

/** The week that contains [now], or null if nothing was worked in it. */
fun HomeState.thisWeek(firstDayOfWeek: java.time.DayOfWeek, now: Instant): WeekSection? {
    val today = now.atZone(ZoneId.systemDefault()).toLocalDate()
    return ShiftHistory.byWeek(shifts, firstDayOfWeek, now)
        .firstOrNull { today in it.firstDay..it.lastDay }
}
