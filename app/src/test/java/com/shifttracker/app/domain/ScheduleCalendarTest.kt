package com.shifttracker.app.domain

import com.google.common.truth.Truth.assertThat
import com.shifttracker.app.model.PlannedShift
import com.shifttracker.app.model.Schedule
import org.junit.Test
import java.time.DayOfWeek
import java.time.DayOfWeek.FRIDAY
import java.time.DayOfWeek.MONDAY
import java.time.DayOfWeek.SATURDAY
import java.time.DayOfWeek.THURSDAY
import java.time.DayOfWeek.TUESDAY
import java.time.DayOfWeek.WEDNESDAY
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

class ScheduleCalendarTest {

    private val berlin = ZoneId.of("Europe/Berlin")

    // Monday 7 December 2026 is an ordinary week without a clock change.
    private fun at(text: String, zone: ZoneId = berlin): Instant =
        LocalDateTime.parse(text).atZone(zone).toInstant()

    private fun schedule(
        start: String,
        end: String,
        vararg days: DayOfWeek = arrayOf(MONDAY, TUESDAY, WEDNESDAY, THURSDAY, FRIDAY),
        before: Int = 60,
        after: Int? = null,
        id: Long = 1,
    ) = Schedule(
        id = id,
        workplaceId = 1,
        days = days.toSet(),
        startTime = LocalTime.parse(start),
        endTime = LocalTime.parse(end),
        windowBeforeMinutes = before,
        windowAfterMinutes = after,
    )

    private fun matches(schedule: Schedule, time: String) =
        ScheduleCalendar.matching(listOf(schedule), at(time), berlin) != null

    private fun plan(date: String, start: String, end: String, id: Long = 0) = PlannedShift(
        id = id,
        workplaceId = 2,
        date = LocalDate.parse(date),
        startTime = LocalTime.parse(start),
        endTime = LocalTime.parse(end),
    )

    @Test
    fun `a single shift collides with a weekly one at the same time`() {
        val office = listOf(schedule("09:00", "17:00"))
        fun clash(plan: PlannedShift, planned: List<PlannedShift> = emptyList()) =
            ScheduleCalendar.clashOf(plan, office, planned, berlin)

        assertThat(clash(plan("2026-12-07", "16:00", "20:00"))?.scheduleId).isEqualTo(1)
        // One after the other is fine, and so is a free day.
        assertThat(clash(plan("2026-12-07", "17:00", "20:00"))).isNull()
        assertThat(clash(plan("2026-12-12", "09:00", "17:00"))).isNull()
        // The night before reaches into the morning.
        assertThat(clash(plan("2026-12-06", "22:00", "09:30"))?.date)
            .isEqualTo(LocalDate.parse("2026-12-07"))
        // A shift never collides with its own earlier version.
        val saved = plan("2026-12-12", "09:00", "17:00", id = 5)
        assertThat(clash(saved.copy(endTime = LocalTime.of(18, 0)), listOf(saved))).isNull()
        assertThat(clash(saved.copy(id = 0), listOf(saved))?.plannedId).isEqualTo(5)
    }

    @Test
    fun `a weekly shift collides with others still to come`() {
        val today = LocalDate.parse("2026-12-07")
        val office = schedule("09:00", "17:00", MONDAY)
        fun clash(series: Schedule, vararg others: Schedule, planned: List<PlannedShift> = emptyList()) =
            ScheduleCalendar.clashOf(series, others.toList(), planned, today, berlin)

        val evening = schedule("16:00", "22:00", MONDAY, id = 0)
        assertThat(clash(evening, office)?.date).isEqualTo(today)
        assertThat(clash(office.copy(endTime = LocalTime.of(18, 0)), office)).isNull()
        assertThat(clash(schedule("17:00", "22:00", MONDAY, id = 0), office)).isNull()
        assertThat(clash(schedule("22:00", "10:00", DayOfWeek.SUNDAY, id = 0), office)?.date)
            .isEqualTo(LocalDate.parse("2026-12-14"))
        // A series that starts months from now, one that is over by then, and a single far-off day.
        val spring = LocalDate.parse("2027-04-05")
        assertThat(clash(evening, office.copy(firstDate = spring))?.date).isEqualTo(spring)
        assertThat(clash(evening.copy(firstDate = spring), office.copy(lastDate = today))).isNull()
        assertThat(clash(evening, planned = listOf(plan("2027-04-05", "20:00", "23:00", id = 3)))?.plannedId)
            .isEqualTo(3)
        assertThat(clash(evening, planned = listOf(plan("2026-11-30", "20:00", "23:00", id = 3)))).isNull()
    }

    @Test
    fun `arrival counts from the window opening until the shift ends`() {
        val office = schedule("09:00", "17:00")

        assertThat(matches(office, "2026-12-07T07:59")).isFalse()
        assertThat(matches(office, "2026-12-07T08:00")).isTrue()
        assertThat(matches(office, "2026-12-07T12:30")).isTrue()
        assertThat(matches(office, "2026-12-07T17:00")).isTrue()
        assertThat(matches(office, "2026-12-07T17:01")).isFalse()
    }

    @Test
    fun `the window can close before the shift ends`() {
        val office = schedule("09:00", "17:00", after = 90)

        assertThat(matches(office, "2026-12-07T10:30")).isTrue()
        assertThat(matches(office, "2026-12-07T10:31")).isFalse()
    }

    @Test
    fun `days off do not match`() {
        assertThat(matches(schedule("09:00", "17:00"), "2026-12-12T09:00")).isFalse()
    }

    @Test
    fun `a weekly shift keeps to its first and last day and leaves out days off`() {
        val january = schedule("09:00", "17:00", MONDAY).copy(
            firstDate = LocalDate.of(2027, 1, 5),
            lastDate = LocalDate.of(2027, 1, 25),
            skippedDates = setOf(LocalDate.of(2027, 1, 18)),
        )
        val extra = PlannedShift(
            id = 7,
            workplaceId = 1,
            date = LocalDate.of(2027, 1, 18),
            startTime = LocalTime.of(12, 0),
            endTime = LocalTime.of(15, 0),
        )
        val shifts = ScheduleCalendar.between(
            listOf(january),
            listOf(extra),
            LocalDate.of(2027, 1, 1),
            LocalDate.of(2027, 2, 28),
            berlin,
        )
        assertThat(shifts.map { it.date.dayOfMonth to it.plannedId })
            .containsExactly(11 to null, 18 to 7L, 25 to null).inOrder()
        assertThat(matches(january, "2027-01-18T09:00")).isFalse()
        assertThat(matches(january, "2027-01-25T09:00")).isTrue()
    }

    @Test
    fun `an overnight shift belongs to the day it starts`() {
        val night = schedule("22:00", "06:00", FRIDAY)

        assertThat(night.endsNextDay).isTrue()
        assertThat(matches(night, "2026-12-11T21:30")).isTrue()
        assertThat(matches(night, "2026-12-12T01:00")).isTrue()
        assertThat(matches(night, "2026-12-12T06:01")).isFalse()
        assertThat(matches(night, "2026-12-12T22:00")).isFalse()
    }

    @Test
    fun `a window can open before midnight for a shift just after it`() {
        assertThat(matches(schedule("00:30", "08:00", SATURDAY), "2026-12-11T23:45")).isTrue()
    }

    @Test
    fun `with two shifts in reach the nearest start wins`() {
        val early = schedule("06:00", "14:00", id = 1)
        val late = schedule("14:00", "22:00", id = 2)

        fun match(time: String) =
            ScheduleCalendar.matching(listOf(early, late), at(time), berlin)?.scheduleId

        assertThat(match("2026-12-07T06:05")).isEqualTo(1)
        assertThat(match("2026-12-07T13:20")).isEqualTo(2)
    }

    @Test
    fun `equal start and end mean a full day`() {
        val occurrence = ScheduleCalendar.occurrence(
            schedule("08:00", "08:00", MONDAY),
            LocalDate.parse("2026-12-07"),
            berlin,
        )

        assertThat(Duration.between(occurrence.start, occurrence.end)).isEqualTo(Duration.ofHours(24))
    }

    @Test
    fun `a night shift loses an hour when clocks go forward and gains one when they go back`() {
        val night = schedule("22:00", "06:00", SATURDAY)
        fun hours(date: String): Long {
            val occurrence = ScheduleCalendar.occurrence(night, LocalDate.parse(date), berlin)
            return Duration.between(occurrence.start, occurrence.end).toHours()
        }

        assertThat(hours("2026-03-28")).isEqualTo(7)
        assertThat(hours("2026-10-24")).isEqualTo(9)
        assertThat(hours("2026-12-12")).isEqualTo(8)
    }

    @Test
    fun `nine o'clock stays nine o'clock on both sides of a clock change`() {
        val office = schedule("09:00", "17:00", FRIDAY, MONDAY)
        fun startHour(date: String) =
            ScheduleCalendar.occurrence(office, LocalDate.parse(date), berlin)
                .start.atZone(berlin).toLocalTime()

        assertThat(startHour("2026-03-27")).isEqualTo(LocalTime.of(9, 0))
        assertThat(startHour("2026-03-30")).isEqualTo(LocalTime.of(9, 0))
    }

    @Test
    fun `a start inside the skipped hour moves to a time that exists and still ends later`() {
        val occurrence = ScheduleCalendar.occurrence(
            schedule("02:30", "03:10", DayOfWeek.SUNDAY),
            LocalDate.parse("2026-03-29"),
            berlin,
        )

        assertThat(occurrence.start).isEqualTo(at("2026-03-29T03:30"))
        assertThat(occurrence.end).isEqualTo(at("2026-03-29T04:10"))
    }

    @Test
    fun `current shift is shown until it ends, then the next one`() {
        val office = schedule("09:00", "17:00", MONDAY, WEDNESDAY)
        fun next(time: String) =
            ScheduleCalendar.currentOrNext(listOf(office), at(time), berlin)?.start

        assertThat(next("2026-12-07T06:00")).isEqualTo(at("2026-12-07T09:00"))
        assertThat(next("2026-12-07T16:59")).isEqualTo(at("2026-12-07T09:00"))
        assertThat(next("2026-12-07T17:00")).isEqualTo(at("2026-12-09T09:00"))
        assertThat(next("2026-12-09T18:00")).isEqualTo(at("2026-12-14T09:00"))
    }

    @Test
    fun `during a night shift the shift from yesterday is the current one`() {
        val night = schedule("22:00", "06:00", MONDAY)

        val current = ScheduleCalendar.currentOrNext(listOf(night), at("2026-12-08T03:00"), berlin)

        assertThat(current?.date).isEqualTo(LocalDate.parse("2026-12-07"))
    }

    @Test
    fun `no schedule means nothing matches`() {
        val now = at("2026-12-07T09:00")

        assertThat(ScheduleCalendar.matching(emptyList(), now, berlin)).isNull()
        assertThat(ScheduleCalendar.currentOrNext(emptyList(), now, berlin)).isNull()
    }
}
