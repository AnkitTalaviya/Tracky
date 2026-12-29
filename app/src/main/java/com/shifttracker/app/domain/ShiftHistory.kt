package com.shifttracker.app.domain

import com.shifttracker.app.model.DayOff
import com.shifttracker.app.model.Shift
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

/** Why a shift deserves a second look. */
enum class ReviewReason { START_UNCERTAIN, END_UNCERTAIN, END_MISSING, STILL_RUNNING, OVERLAPS, VERY_LONG }

data class DaySection(
    val date: LocalDate,
    val total: Duration,
    val shifts: List<Shift>,
    val dayOff: DayOff? = null,
) {
    val rows: List<HistoryRow>
        get() = listOfNotNull(dayOff?.let(HistoryRow::Off)) + shifts.map(HistoryRow::Worked)
}

sealed interface HistoryRow {
    data class Worked(val shift: Shift) : HistoryRow

    data class Off(val day: DayOff) : HistoryRow
}

data class WeekSection(val firstDay: LocalDate, val total: Duration, val days: List<DaySection>) {
    val lastDay: LocalDate
        get() = firstDay.plusDays(6)
}

/** Somewhere shifts were worked. [name] is null for shifts without a workplace. */
data class Place(val key: String, val name: String?)

object ShiftHistory {

    private val VERY_LONG: Duration = Duration.ofHours(24)

    /** The day a shift belongs to is the day it started, in the zone it was recorded in. */
    fun dayOf(shift: Shift): LocalDate = shift.start.at.atZone(shift.zone).toLocalDate()

    /** Identifies the workplace of a shift, even one that has been deleted since. */
    fun placeKey(shift: Shift): String = placeKey(shift.workplaceId, shift.workplaceName)

    fun placeKey(day: DayOff): String = placeKey(day.workplaceId, day.workplaceName)

    private fun placeKey(id: Long?, name: String?): String =
        id?.let { "id:$it" } ?: name?.let { "name:$it" } ?: "none"

    /** Whether every word of [query] occurs somewhere in [text]. */
    fun matches(query: String, text: String): Boolean =
        query.split(' ', ',').filter { it.isNotBlank() }.all { text.contains(it, ignoreCase = true) }

    /** Every place that occurs in [shifts], by name. */
    fun placesOf(shifts: List<Shift>): List<Place> = shifts
        .map { Place(placeKey(it), it.workplaceName) }
        .distinctBy { it.key }
        .sortedWith(compareBy(nullsLast(String.CASE_INSENSITIVE_ORDER)) { it.name })

    /**
     * Weeks, days and the shifts of a day, all newest first or all oldest first. Shifts with no known
     * end count as zero in the totals.
     */
    fun byWeek(
        shifts: List<Shift>,
        firstDayOfWeek: DayOfWeek,
        now: Instant,
        newestFirst: Boolean = true,
        daysOff: List<DayOff> = emptyList(),
    ): List<WeekSection> {
        val weeks = newestWeekFirst(shifts, daysOff, firstDayOfWeek, now)
        if (newestFirst) return weeks
        return weeks.reversed().map { week ->
            week.copy(days = week.days.reversed().map { it.copy(shifts = it.shifts.reversed()) })
        }
    }

    private fun newestWeekFirst(
        shifts: List<Shift>,
        daysOff: List<DayOff>,
        firstDayOfWeek: DayOfWeek,
        now: Instant,
    ): List<WeekSection> {
        val worked = shifts.groupBy { dayOf(it) }
        val off = daysOff.associateBy { it.date }
        return (worked.keys + off.keys)
            .map { date ->
                val day = worked[date].orEmpty()
                DaySection(date, total(day, now), day.sortedByDescending { it.start.at }, off[date])
            }
            .groupBy { it.date.with(TemporalAdjusters.previousOrSame(firstDayOfWeek)) }
            .map { (firstDay, days) ->
                WeekSection(
                    firstDay = firstDay,
                    total = days.fold(Duration.ZERO) { sum, day -> sum + day.total },
                    days = days.sortedByDescending { it.date },
                )
            }
            .sortedByDescending { it.firstDay }
    }

    fun total(shifts: List<Shift>, now: Instant): Duration =
        shifts.fold(Duration.ZERO) { sum, shift -> sum + (shift.duration(now) ?: Duration.ZERO) }

    /** Everything worth checking, keyed by shift ID. Shifts with nothing to check are left out. */
    fun reviewReasons(shifts: List<Shift>, now: Instant): Map<Long, Set<ReviewReason>> {
        val overlapping = overlappingIds(shifts, now)
        return shifts
            .associate { it.id to reasonsFor(it, it.id in overlapping, now) }
            .filterValues { it.isNotEmpty() }
    }

    private fun reasonsFor(shift: Shift, overlaps: Boolean, now: Instant): Set<ReviewReason> =
        buildSet {
            if (shift.isEndMissing) add(ReviewReason.END_MISSING)
            if (shift.isActive && now >= shift.overdueAt) add(ReviewReason.STILL_RUNNING)
            if (shift.start.needsReview) add(ReviewReason.START_UNCERTAIN)
            if (shift.end?.needsReview == true) add(ReviewReason.END_UNCERTAIN)
            if (overlaps) add(ReviewReason.OVERLAPS)
            if (!shift.isActive && (shift.duration(now) ?: Duration.ZERO) > VERY_LONG) {
                add(ReviewReason.VERY_LONG)
            }
        }

    /**
     * The recorded shift that one from [start] to [end] would collide with. Without an [end], only
     * the start is compared. Seconds do not count, because they are never shown.
     */
    fun clashOf(id: Long?, start: Instant, end: Instant?, shifts: List<Shift>, now: Instant): Shift? {
        val from = start.truncatedTo(ChronoUnit.MINUTES)
        val to = end?.truncatedTo(ChronoUnit.MINUTES) ?: from.plus(1, ChronoUnit.MINUTES)
        return shifts.filter { it.id != id }.sortedBy { it.start.at }.firstOrNull { shift ->
            val otherEnd = shift.end?.at ?: if (shift.isActive) now else return@firstOrNull false
            from < otherEnd.truncatedTo(ChronoUnit.MINUTES) &&
                shift.start.at.truncatedTo(ChronoUnit.MINUTES) < to
        }
    }

    private fun overlappingIds(shifts: List<Shift>, now: Instant): Set<Long> {
        val spans = shifts
            .mapNotNull { shift ->
                val end = shift.end?.at ?: if (shift.isActive) now else return@mapNotNull null
                Triple(
                    shift.id,
                    shift.start.at.truncatedTo(ChronoUnit.MINUTES),
                    end.truncatedTo(ChronoUnit.MINUTES),
                )
            }
            .sortedBy { it.second }
        val result = mutableSetOf<Long>()
        // Sorted by start, so it is enough to compare each shift with the latest end seen so far.
        var latest: Triple<Long, Instant, Instant>? = null
        for (span in spans) {
            val previous = latest
            if (previous != null && span.second < previous.third) {
                result += previous.first
                result += span.first
            }
            if (previous == null || span.third > previous.third) latest = span
        }
        return result
    }
}
