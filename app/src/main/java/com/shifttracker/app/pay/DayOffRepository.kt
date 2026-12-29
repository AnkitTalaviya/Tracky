package com.shifttracker.app.pay

import androidx.room3.withWriteTransaction
import com.shifttracker.app.data.AppDatabase
import com.shifttracker.app.domain.DaysOff
import com.shifttracker.app.domain.ScheduleCalendar
import com.shifttracker.app.domain.ShiftHistory
import com.shifttracker.app.model.DayOff
import com.shifttracker.app.model.DayOffKind
import com.shifttracker.app.model.PlannedShift
import com.shifttracker.app.plans.PlanRepository
import kotlinx.coroutines.flow.Flow
import java.time.Clock
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId

/** What saving a day off, or several, would do. */
class DayOffPlan(
    val days: List<LocalDate>,
    /** Single shifts on these days. Nobody can work them, so they are deleted. */
    val shiftsToRemove: List<PlannedShift>,
    /** How many of the days have a recorded shift, which is paid as well. */
    val workedDays: Int,
    /** Length of the shift that would have been on the first of the days, if there is one. */
    val usualMinutes: Int?,
    val usualWorkplaceId: Long?,
)

/** Vacation, sick days and public holidays. */
class DayOffRepository(
    private val database: AppDatabase,
    private val plans: PlanRepository,
    private val clock: Clock = Clock.systemUTC(),
) {
    private val daysOff = database.daysOff()

    val all: Flow<List<DayOff>> = daysOff.observeAll()

    suspend fun get(id: Long): DayOff? = daysOff.get(id)

    /** Days entered together with this one, itself included. */
    suspend fun together(day: DayOff): List<DayOff> =
        if (day.batch == 0L) listOf(day) else daysOff.all().filter { it.batch == day.batch }

    suspend fun plan(from: LocalDate, to: LocalDate): DayOffPlan {
        val planned = database.plannedShifts().all()
        val shifts = ScheduleCalendar.between(
            database.schedules().all(), planned, from, maxOf(from, to), ZoneId.systemDefault(),
        )
        val days = DaysOff.counted(from, to, shifts.map { it.date }.toSet())
        val first = shifts.filter { it.date == days.first() }
        return DayOffPlan(
            days = days,
            shiftsToRemove = planned.filter { it.date in days },
            workedDays = database.shifts().all().map(ShiftHistory::dayOf).toSet().count { it in days },
            usualMinutes = first.takeIf { it.isNotEmpty() }
                ?.sumOf { Duration.between(it.start, it.end).toMinutes() }
                ?.coerceAtMost(MINUTES_PER_DAY)?.toInt(),
            usualWorkplaceId = first.firstOrNull()?.workplaceId,
        )
    }

    suspend fun add(days: List<LocalDate>, kind: DayOffKind, paidMinutes: Int, workplaceId: Long?) {
        val name = nameOf(workplaceId)
        val batch = clock.millis()
        store(days.map { DayOff(0, it, kind, paidMinutes, workplaceId, name, batch = batch) })
    }

    suspend fun update(day: DayOff) {
        val old = daysOff.get(day.id) ?: return
        val sameWorkplace = old.workplaceId == day.workplaceId
        store(
            listOf(
                day.copy(
                    workplaceName = if (sameWorkplace) old.workplaceName else nameOf(day.workplaceId),
                    hourlyRate = old.hourlyRate.takeIf { sameWorkplace },
                ),
            ),
        )
    }

    suspend fun delete(days: List<DayOff>) = daysOff.delete(days.map { it.id })

    /** There is one entry a day at most, so a new one takes the place of an old one. */
    private suspend fun store(days: List<DayOff>) {
        val dates = days.map { it.date }.toSet()
        database.withWriteTransaction { daysOff.insert(days) }
        database.plannedShifts().all().filter { it.date in dates }.forEach { plans.delete(it.id) }
    }

    private suspend fun nameOf(workplaceId: Long?): String? =
        workplaceId?.let { database.workplaces().get(it) }?.name

    private companion object {
        const val MINUTES_PER_DAY = 24 * 60L
    }
}
