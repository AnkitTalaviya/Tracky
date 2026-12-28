package com.shifttracker.app.domain

import com.google.common.truth.Truth.assertThat
import com.shifttracker.app.model.PlannedShift
import com.shifttracker.app.model.Schedule
import com.shifttracker.app.model.Shift
import com.shifttracker.app.model.ShiftTime
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

class PlansTest {
    private val berlin = ZoneId.of("Europe/Berlin")

    private fun at(text: String): Instant = LocalDateTime.parse(text).atZone(berlin).toInstant()

    private fun plan(date: String, start: String = "09:00", end: String = "17:00", id: Long = 1) =
        PlannedShift(
            id = id,
            workplaceId = 1,
            date = LocalDate.parse(date),
            startTime = LocalTime.parse(start),
            endTime = LocalTime.parse(end),
        )

    private fun shift(start: String, end: String?, active: Boolean = false) = Shift(
        workplaceId = 1,
        workplaceName = null,
        zone = berlin,
        start = ShiftTime.manual(at(start)),
        end = end?.let { ShiftTime.manual(at(it)) },
        activeSlot = if (active) Shift.ACTIVE else null,
    )

    @Test
    fun `a planned shift opens the automatic start like a schedule`() {
        val planned = listOf(plan("2026-12-12"))
        fun matches(time: String) =
            ScheduleCalendar.matching(emptyList(), at(time), berlin, planned)?.plannedId

        assertThat(matches("2026-12-12T07:59")).isNull()
        assertThat(matches("2026-12-12T08:00")).isEqualTo(1)
        assertThat(matches("2026-12-12T17:00")).isEqualTo(1)
        assertThat(matches("2026-12-19T09:00")).isNull()
    }

    @Test
    fun `the next shift is whichever comes first, however far away`() {
        val weekly = Schedule(3, 1, setOf(DayOfWeek.MONDAY), LocalTime.of(9, 0), LocalTime.of(17, 0))
        val now = at("2026-12-09T12:00")
        val soon = plan("2026-12-12", id = 5)
        val far = plan("2027-06-01", id = 6)

        val next = ScheduleCalendar.currentOrNext(listOf(weekly), now, berlin, listOf(far, soon))
        assertThat(next?.plannedId).isEqualTo(5)
        assertThat(next?.scheduleId).isNull()
        assertThat(ScheduleCalendar.currentOrNext(listOf(weekly), now, berlin, listOf(far))?.scheduleId)
            .isEqualTo(3)
        assertThat(ScheduleCalendar.currentOrNext(emptyList(), now, berlin, listOf(far))?.plannedId)
            .isEqualTo(6)
    }

    @Test
    fun `a finished plan is asked about only if nothing was recorded`() {
        val now = at("2026-12-10T12:00")
        val night = plan("2026-12-08", "22:00", "06:00")
        fun unanswered(vararg shifts: Shift) =
            Plans.overview(listOf(night), shifts.toList(), now, berlin).unanswered.size

        assertThat(unanswered()).isEqualTo(1)
        assertThat(unanswered(shift("2026-12-09T05:00", "2026-12-09T07:00"))).isEqualTo(0)
        assertThat(unanswered(shift("2026-12-08T22:30", null))).isEqualTo(0)
        assertThat(unanswered(shift("2026-12-09T06:00", "2026-12-09T07:00"))).isEqualTo(1)
        assertThat(unanswered(shift("2026-12-08T20:00", null, active = true))).isEqualTo(0)
    }

    @Test
    fun `plans are upcoming until they end, soonest first`() {
        val plans = listOf(plan("2026-12-20", id = 1), plan("2026-12-10", id = 2))
        val overview = Plans.overview(plans, emptyList(), at("2026-12-10T16:59"), berlin)
        assertThat(overview.upcoming.map { it.id }).containsExactly(2L, 1L).inOrder()
        assertThat(overview.unanswered).isEmpty()
    }

    @Test
    fun `the reminder counts real time before the start, even when clocks change`() {
        assertThat(Plans.reminderAt(plan("2026-12-12"), berlin)).isNull()
        // On 28 March 2027 the hour from two to three is skipped.
        val plan = plan("2027-03-28", "06:00", "10:00").copy(reminderMinutes = 360)
        assertThat(Plans.reminderAt(plan, berlin)).isEqualTo(at("2027-03-27T23:00"))
    }

    @Test
    fun `a plan lasts a day at most`() {
        fun fits(start: String, end: String) =
            Plans.canBePlanned(LocalDateTime.parse(start), LocalDateTime.parse(end))
        assertThat(fits("2026-12-12T09:00", "2026-12-13T09:00")).isTrue()
        assertThat(fits("2026-12-12T09:00", "2026-12-13T09:01")).isFalse()
        assertThat(fits("2026-12-12T09:00", "2026-12-12T09:00")).isFalse()
    }
}
