package com.shifttracker.app.tracking

import androidx.room3.withWriteTransaction
import com.shifttracker.app.data.AppDatabase
import com.shifttracker.app.domain.Occurrence
import com.shifttracker.app.domain.ScheduleCalendar
import com.shifttracker.app.model.Presence
import com.shifttracker.app.model.Schedule
import com.shifttracker.app.model.Workplace
import com.shifttracker.app.model.WorkplaceMonitoring
import com.shifttracker.app.model.without
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Saves workplaces and schedules, and keeps the geofences in step with them. */
class WorkplaceRepository(
    private val database: AppDatabase,
    private val trackingSync: TrackingSync,
    private val standardRate: suspend () -> Long? = { null },
) {
    private val workplaces = database.workplaces()
    private val schedules = database.schedules()

    val all: Flow<List<Workplace>> = workplaces.observeAll()

    /** The weekly shifts as they take place, without days off. To edit one, use [schedule]. */
    val allSchedules: Flow<List<Schedule>> =
        combine(schedules.observeAll(), database.daysOff().observeAll()) { weekly, off -> weekly.without(off) }

    suspend fun workplace(id: Long): Workplace? = workplaces.get(id)

    suspend fun schedule(id: Long): Schedule? = schedules.get(id)

    /**
     * @param measuredAt when the location was taken on the spot, or null if it did not change. The
     *   phone was at the workplace at that moment, so that counts as already having arrived.
     * @param keepEarlierPay after a change of the hourly rate, shifts recorded here so far go on
     *   being paid at the old one.
     */
    suspend fun save(
        workplace: Workplace,
        measuredAt: Instant?,
        keepEarlierPay: Boolean = true,
    ): Long {
        val standard = standardRate()
        val id = database.withWriteTransaction {
            val previous = workplaces.get(workplace.id)
            val id = if (previous == null) {
                workplaces.insert(workplace)
            } else {
                workplaces.update(workplace)
                if (previous.name != workplace.name) {
                    database.shifts().renameWorkplace(workplace.id, workplace.name)
                    database.daysOff().renameWorkplace(workplace.id, workplace.name)
                }
                val oldRate = previous.hourlyRate ?: standard
                if (keepEarlierPay && previous.hourlyRate != workplace.hourlyRate && oldRate != null) {
                    database.shifts().keepRateAtWorkplace(workplace.id, oldRate)
                    database.daysOff().keepRateAtWorkplace(workplace.id, oldRate, LocalDate.now())
                }
                workplace.id
            }
            if (measuredAt != null) {
                val known = database.tracking().monitoring(id) ?: WorkplaceMonitoring(id)
                database.tracking().saveMonitoring(
                    known.copy(
                        presence = Presence.INSIDE,
                        lastEventAt = measuredAt,
                        awaitingFirstReport = true,
                    ),
                )
            } else if (previous != null && previous.isElsewhereThan(workplace)) {
                // Picked on the map. What was known about the old spot says nothing about this one.
                database.tracking().monitoring(id)?.let {
                    database.tracking().saveMonitoring(
                        it.copy(presence = Presence.UNKNOWN, awaitingFirstReport = true),
                    )
                }
            }
            id
        }
        trackingSync.sync(SyncReason.WORKPLACES_CHANGED)
        return id
    }

    suspend fun setEnabled(id: Long, enabled: Boolean) {
        val workplace = workplaces.get(id) ?: return
        workplaces.update(workplace.copy(enabled = enabled))
        trackingSync.sync(SyncReason.WORKPLACES_CHANGED)
    }

    /** Recorded shifts are kept. They remember the workplace by name. */
    suspend fun delete(id: Long) {
        trackingSync.forget(id)
        // The rate goes with the workplace, but what was earned there must not change.
        workplaces.get(id)?.hourlyRate?.let {
            database.shifts().keepRateAtWorkplace(id, it)
            database.daysOff().keepRateAtWorkplace(id, it, LocalDate.now())
        }
        workplaces.delete(id)
    }

    suspend fun saveSchedule(schedule: Schedule): Long =
        if (schedule.id == 0L) {
            schedules.insert(schedule)
        } else {
            schedules.update(schedule)
            schedule.id
        }

    /** The first shift still to come that is at the same time as the weekly shift [schedule]. */
    suspend fun clashOf(schedule: Schedule): Occurrence? {
        val others = database.weeklyShifts()
        val planned = database.plannedShifts().all()
        return withContext(Dispatchers.Default) {
            ScheduleCalendar.clashOf(schedule, others, planned, LocalDate.now(), ZoneId.systemDefault())
        }
    }

    /** Takes one day out of a weekly shift, or puts it back. */
    suspend fun setSkipped(id: Long, date: LocalDate, skipped: Boolean) {
        val schedule = schedules.get(id) ?: return
        val dates = if (skipped) schedule.skippedDates + date else schedule.skippedDates - date
        schedules.update(schedule.copy(skippedDates = dates))
    }

    suspend fun deleteSchedule(id: Long) = schedules.delete(id)

    private fun Workplace.isElsewhereThan(other: Workplace) =
        latitude != other.latitude || longitude != other.longitude
}
