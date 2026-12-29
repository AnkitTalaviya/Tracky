package com.shifttracker.app.domain

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

/** One shift as it stands in the calendar shared with a co-worker. */
data class SharedEvent(val title: String, val start: Instant, val end: Instant)

/** A shift of somebody else, as shown in the schedule. Without times it takes the whole day. */
data class CoworkerShift(
    val title: String,
    val date: LocalDate,
    val startTime: LocalTime?,
    val endTime: LocalTime?,
)

/** Decides what the shared calendar should hold. Pay and notes are never part of it. */
object SharedPlan {
    private const val SEPARATOR = " · "

    fun title(name: String, workplace: String?): String =
        if (workplace == null) name else name + SEPARATOR + workplace

    fun nameIn(title: String): String = title.substringBefore(SEPARATOR)

    /** My shifts that have not begun. Earlier ones stay in the calendar as they are. */
    fun mine(
        name: String,
        shifts: List<Occurrence>,
        workplaceNames: Map<Long, String>,
        now: Instant,
    ): List<SharedEvent> = shifts
        .filter { it.start > now }
        .map { SharedEvent(title(name, workplaceNames[it.workplaceId]), it.start, it.end) }
        .distinct()

    class Changes(val add: List<SharedEvent>, val remove: List<Long>)

    /** @param existing my events in the calendar, by ID. Copies of the same shift are removed. */
    fun changes(existing: Map<Long, SharedEvent>, wanted: List<SharedEvent>): Changes {
        val missing = wanted.toMutableSet()
        val remove = existing.filterNot { (_, event) -> missing.remove(event) }.keys.toList()
        return Changes(missing.toList(), remove)
    }
}
