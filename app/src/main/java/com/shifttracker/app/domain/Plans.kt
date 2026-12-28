package com.shifttracker.app.domain

import com.shifttracker.app.model.PlannedShift
import com.shifttracker.app.model.Shift
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/** Planned shifts sorted by what the user has to do about them. */
data class PlanOverview(
    /** Not over yet, soonest first. */
    val upcoming: List<PlannedShift>,
    /** Over, with nothing recorded at that time. The user has to say whether they took place. */
    val unanswered: List<PlannedShift>,
)

object Plans {

    fun overview(
        planned: List<PlannedShift>,
        shifts: List<Shift>,
        now: Instant,
        zone: ZoneId,
    ): PlanOverview {
        val (over, upcoming) = planned
            .sortedWith(compareBy({ it.date }, { it.startTime }))
            .partition { ScheduleCalendar.occurrence(it, zone).end <= now }
        return PlanOverview(upcoming, over.filterNot { wasRecorded(it, shifts, now, zone) })
    }

    private fun wasRecorded(
        planned: PlannedShift,
        shifts: List<Shift>,
        now: Instant,
        zone: ZoneId,
    ): Boolean {
        val plan = ScheduleCalendar.occurrence(planned, zone)
        return shifts.any { shift ->
            // An unknown end still proves that work began, so only the start counts then.
            val end = shift.end?.at ?: if (shift.isActive) now else shift.start.at.plusSeconds(1)
            shift.start.at < plan.end && end > plan.start
        }
    }

    /** When to remind the user, or null if no reminder is wanted. */
    fun reminderAt(planned: PlannedShift, zone: ZoneId): Instant? = planned.reminderMinutes?.let {
        ScheduleCalendar.occurrence(planned, zone).start.minus(Duration.ofMinutes(it.toLong()))
    }

    /** A plan holds one date and two clock times, so it cannot be longer than a day. */
    fun canBePlanned(start: LocalDateTime, end: LocalDateTime): Boolean =
        end > start && end <= start.plusDays(1)
}
