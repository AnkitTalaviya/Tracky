package com.shifttracker.app.domain

import com.shifttracker.app.model.PlannedShift
import com.shifttracker.app.model.Schedule
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** One concrete shift on the calendar, from a weekly [Schedule] or a single [PlannedShift]. */
data class Occurrence(
    /** ID of the weekly schedule, or null for a planned shift. */
    val scheduleId: Long?,
    /** ID of the planned shift, or null for a weekly schedule. */
    val plannedId: Long?,
    val workplaceId: Long?,
    val startTime: LocalTime,
    val endTime: LocalTime,
    /** The day the shift starts. */
    val date: LocalDate,
    val start: Instant,
    val end: Instant,
    /** Arrivals from here… */
    val windowStart: Instant,
    /** …up to and including here may start the shift automatically. */
    val windowEnd: Instant,
) {
    fun overlaps(other: Occurrence): Boolean = start < other.end && other.start < end

    fun acceptsArrivalAt(time: Instant): Boolean = time in windowStart..windowEnd
}

/**
 * Turns weekly schedules into real moments in time.
 *
 * All arithmetic goes through java.time zones. On the night clocks go forward, a start that falls in
 * the skipped hour moves to the next valid time. On the night they go back, the first of the two
 * identical times is used.
 */
object ScheduleCalendar {

    fun occurrence(planned: PlannedShift, zone: ZoneId): Occurrence =
        occurrence(planned.asSchedule(), planned.date, zone).copy(
            scheduleId = null,
            plannedId = planned.id,
            workplaceId = planned.workplaceId,
        )

    fun occurrence(schedule: Schedule, date: LocalDate, zone: ZoneId): Occurrence {
        val start = date.atTime(schedule.startTime).atZone(zone).toInstant()
        val endDate = if (schedule.endsNextDay) date.plusDays(1) else date
        var end = endDate.atTime(schedule.endTime).atZone(zone).toInstant()
        if (end <= start) {
            // Only possible when a clock change swallows a very short shift.
            end = start.plus(schedule.nominalDuration)
        }
        return Occurrence(
            scheduleId = schedule.id,
            plannedId = null,
            workplaceId = schedule.workplaceId,
            startTime = schedule.startTime,
            endTime = schedule.endTime,
            date = date,
            start = start,
            end = end,
            windowStart = start.minus(Duration.ofMinutes(schedule.windowBeforeMinutes.toLong())),
            windowEnd = schedule.windowAfterMinutes
                ?.let { start.plus(Duration.ofMinutes(it.toLong())) }
                ?: end,
        )
    }

    /** The occurrence whose automatic-start window contains [arrival], preferring the nearest start. */
    fun matching(
        schedules: List<Schedule>,
        arrival: Instant,
        zone: ZoneId,
        planned: List<PlannedShift> = emptyList(),
    ): Occurrence? {
        val today = arrival.atZone(zone).toLocalDate()
        // Yesterday covers overnight shifts; tomorrow covers windows that open before midnight.
        return occurrences(schedules, today.minusDays(1), today.plusDays(1), zone)
            .plus(planned.map { occurrence(it, zone) })
            .filter { it.acceptsArrivalAt(arrival) }
            .minByOrNull { Duration.between(it.start, arrival).abs() }
    }

    /** Every shift that starts from [from] to [to], weekly and single ones together. */
    fun between(
        schedules: List<Schedule>,
        planned: List<PlannedShift>,
        from: LocalDate,
        to: LocalDate,
        zone: ZoneId,
    ): List<Occurrence> = occurrences(schedules, from, to, zone)
        .plus(planned.filter { it.date in from..to }.map { occurrence(it, zone) })
        .sortedBy { it.start }
        .toList()

    /** Those of [shifts] that are at the same time as another one, which nobody can work. */
    fun clashing(shifts: List<Occurrence>): Set<Occurrence> = shifts.filter { shift ->
        shifts.any { it !== shift && it.overlaps(shift) }
    }.toSet()

    /** The first of the existing shifts that [plan] would collide with. */
    fun clashOf(
        plan: PlannedShift,
        schedules: List<Schedule>,
        planned: List<PlannedShift>,
        zone: ZoneId,
    ): Occurrence? {
        val wanted = occurrence(plan, zone)
        // The days around it cover shifts that go past midnight.
        return between(schedules, planned, plan.date.minusDays(1), plan.date.plusDays(1), zone)
            .firstOrNull { it.plannedId != (plan.id.takeIf { id -> id != 0L } ?: -1L) && it.overlaps(wanted) }
    }

    /** The first existing shift from [today] on that the weekly shift [series] would collide with. */
    fun clashOf(
        series: Schedule,
        schedules: List<Schedule>,
        planned: List<PlannedShift>,
        today: LocalDate,
        zone: ZoneId,
    ): Occurrence? {
        val others = schedules.filter { it.id != series.id }
        val from = maxOf(today, series.firstDate ?: today)
        // Once every series has begun, the weeks repeat. The extra ones make up for days off.
        val lastChange = (others.mapNotNull { it.firstDate } + planned.map { it.date } + from).max()
        val to = minOf(lastChange, from.plusYears(2)).plusWeeks(8)
        val wanted = occurrences(listOf(series), from, to, zone).associateBy { it.date }
        return between(others, planned, from.minusDays(1), to.plusDays(1), zone).firstOrNull { other ->
            (-1L..1L).any { wanted[other.date.plusDays(it)]?.overlaps(other) == true }
        }
    }

    /** The shift scheduled right now, or else the next one to start. */
    fun currentOrNext(
        schedules: List<Schedule>,
        now: Instant,
        zone: ZoneId,
        planned: List<PlannedShift> = emptyList(),
    ): Occurrence? {
        val yesterday = now.atZone(zone).toLocalDate().minusDays(1)
        val weekly = schedules.mapNotNull { schedule ->
            // It may begin only next month, or pause for a long holiday.
            val from = maxOf(yesterday, schedule.firstDate ?: yesterday)
            val to = minOf(from.plusYears(1), schedule.lastDate ?: LocalDate.MAX)
            occurrences(listOf(schedule), from, to, zone).firstOrNull { it.end > now }
        }
        return weekly.plus(planned.map { occurrence(it, zone) })
            .filter { it.end > now }
            .minByOrNull { it.start }
    }

    private fun occurrences(
        schedules: List<Schedule>,
        from: LocalDate,
        to: LocalDate,
        zone: ZoneId,
    ): Sequence<Occurrence> = sequence {
        var date = from
        while (date <= to) {
            for (schedule in schedules) {
                if (schedule.startsOn(date)) yield(occurrence(schedule, date, zone))
            }
            date = date.plusDays(1)
        }
    }
}
