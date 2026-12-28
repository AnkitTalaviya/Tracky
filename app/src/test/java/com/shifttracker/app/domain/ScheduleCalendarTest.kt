package com.shifttracker.app.domain

import com.google.common.truth.Truth.assertThat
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
