package com.shifttracker.app.domain

import com.google.common.truth.Truth.assertThat
import com.shifttracker.app.model.Shift
import com.shifttracker.app.model.ShiftTime
import org.junit.Test
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class ShiftHistoryTest {

    private val berlin = ZoneId.of("Europe/Berlin")
    private val now = at("2026-12-20T12:00")

    private fun at(text: String): Instant = LocalDateTime.parse(text).atZone(berlin).toInstant()

    private fun shift(id: Long, start: String, end: String?, active: Boolean = false) = Shift(
        id = id,
        workplaceId = 1,
        workplaceName = "Office",
        zone = berlin,
        start = ShiftTime.manual(at(start)),
        end = end?.let { ShiftTime.manual(at(it)) },
        activeSlot = if (active) Shift.ACTIVE else null,
    )

    @Test
    fun `groups shifts by week and day, newest first`() {
        val weeks = ShiftHistory.byWeek(
            listOf(
                shift(1, "2026-12-07T08:00", "2026-12-07T12:00"),
                shift(2, "2026-12-07T13:00", "2026-12-07T17:00"),
                shift(3, "2026-12-13T09:00", "2026-12-13T10:00"),
                shift(4, "2026-12-14T09:00", "2026-12-14T10:30"),
            ),
            DayOfWeek.MONDAY,
            now,
        )

        assertThat(weeks.map { it.firstDay })
            .containsExactly(LocalDate.of(2026, 12, 14), LocalDate.of(2026, 12, 7)).inOrder()
        assertThat(weeks[1].total).isEqualTo(Duration.ofHours(9))
        assertThat(weeks[1].days.first().date).isEqualTo(LocalDate.of(2026, 12, 13))
        assertThat(weeks[1].days.last().shifts.map { it.id }).containsExactly(2L, 1L).inOrder()
    }

    @Test
    fun `oldest first turns weeks, days and shifts around`() {
        val shifts = listOf(
            shift(1, "2026-12-07T08:00", "2026-12-07T12:00"),
            shift(2, "2026-12-07T13:00", "2026-12-07T17:00"),
            shift(3, "2026-12-13T09:00", "2026-12-13T10:00"),
            shift(4, "2026-12-14T09:00", "2026-12-14T10:30"),
        )
        fun order(newestFirst: Boolean) =
            ShiftHistory.byWeek(shifts, DayOfWeek.MONDAY, now, newestFirst)
                .flatMap { it.days }.flatMap { it.shifts }.map { it.id }
        assertThat(order(newestFirst = false)).containsExactly(1L, 2L, 3L, 4L).inOrder()
        assertThat(order(newestFirst = true)).containsExactly(4L, 3L, 2L, 1L).inOrder()
    }

    @Test
    fun `places include deleted workplaces and shifts without one`() {
        val office = shift(1, "2026-12-07T08:00", "2026-12-07T12:00")
        val shifts = listOf(
            office.copy(workplaceId = null, workplaceName = null),
            office,
            office.copy(id = 2),
            office.copy(workplaceId = null, workplaceName = "bar"),
        )
        assertThat(ShiftHistory.placesOf(shifts)).containsExactly(
            Place("name:bar", "bar"),
            Place("id:1", "Office"),
            Place("none", null),
        ).inOrder()
    }

    @Test
    fun `weeks can start on Sunday`() {
        val weeks = ShiftHistory.byWeek(
            listOf(shift(1, "2026-12-13T09:00", "2026-12-13T10:00")),
            DayOfWeek.SUNDAY,
            now,
        )
        assertThat(weeks.single().firstDay).isEqualTo(LocalDate.of(2026, 12, 13))
    }

    @Test
    fun `an overnight shift belongs to the day it starts`() {
        val night = shift(1, "2026-12-13T22:00", "2026-12-14T06:00")
        val week = ShiftHistory.byWeek(listOf(night), DayOfWeek.MONDAY, now).single()
        assertThat(week.days.single().date).isEqualTo(LocalDate.of(2026, 12, 13))
        assertThat(week.total).isEqualTo(Duration.ofHours(8))
    }

    @Test
    fun `durations count real hours on the nights the clocks change`() {
        val spring = shift(1, "2026-03-28T22:00", "2026-03-29T06:00")
        val autumn = shift(2, "2026-10-24T22:00", "2026-10-25T06:00")
        assertThat(spring.duration(now)).isEqualTo(Duration.ofHours(7))
        assertThat(autumn.duration(now)).isEqualTo(Duration.ofHours(9))
    }

    @Test
    fun `a duration always matches the times shown next to it`() {
        val shift = shift(1, "2026-12-07T08:57:50", "2026-12-07T17:02:10")
        assertThat(shift.duration(now)).isEqualTo(Duration.ofMinutes(8 * 60 + 5))
    }

    @Test
    fun `shifts with doubtful times are flagged`() {
        val uncertain = shift(1, "2026-12-01T09:00", "2026-12-01T17:00")
            .let { it.copy(start = it.start.copy(needsReview = true)) }
        val reasons = ShiftHistory.reviewReasons(
            listOf(
                uncertain,
                shift(2, "2026-12-02T09:00", null),
                shift(3, "2026-12-03T09:00", "2026-12-04T10:00"),
                shift(4, "2026-12-05T09:00", "2026-12-05T17:00"),
                shift(5, "2026-12-05T16:00", "2026-12-05T18:00"),
                shift(6, "2026-12-06T09:00", "2026-12-06T17:00"),
                shift(7, "2026-12-06T17:00", "2026-12-06T18:00"),
                shift(8, "2026-12-19T09:00", null, active = true),
            ),
            now,
        )
        assertThat(reasons).containsExactly(
            1L, setOf(ReviewReason.START_UNCERTAIN),
            2L, setOf(ReviewReason.END_MISSING),
            3L, setOf(ReviewReason.VERY_LONG),
            4L, setOf(ReviewReason.OVERLAPS),
            5L, setOf(ReviewReason.OVERLAPS),
            8L, setOf(ReviewReason.STILL_RUNNING),
        )
    }

    @Test
    fun `finds the recorded shift at the same time`() {
        val shifts = listOf(
            shift(1, "2026-12-05T09:00", "2026-12-05T17:00:40"),
            shift(2, "2026-12-06T09:00", null),
            shift(3, "2026-12-20T09:00", null, active = true),
        )
        fun clash(start: String, end: String?, id: Long? = null) =
            ShiftHistory.clashOf(id, at(start), end?.let(::at), shifts, now)?.id

        assertThat(clash("2026-12-05T16:00", "2026-12-05T18:00")).isEqualTo(1)
        assertThat(clash("2026-12-05T16:00", null)).isEqualTo(1)
        assertThat(clash("2026-12-05T10:00", "2026-12-05T18:00", id = 1)).isNull()
        // Seconds are never shown, so they must not cause an alert.
        assertThat(clash("2026-12-05T17:00", "2026-12-05T18:00")).isNull()
        assertThat(clash("2026-12-06T08:00", "2026-12-06T18:00")).isNull()
        assertThat(clash("2026-12-20T08:00", "2026-12-20T10:00")).isEqualTo(3)
    }

    @Test
    fun `impossible edits are refused`() {
        fun problem(start: String, end: EndChoice) = ShiftEdit(null, at(start), end, "").problem(now)
        assertThat(problem("2026-12-21T09:00", EndChoice.Unknown))
            .isEqualTo(EditProblem.START_IN_FUTURE)
        assertThat(problem("2026-12-19T09:00", EndChoice.At(at("2026-12-19T09:00"))))
            .isEqualTo(EditProblem.END_BEFORE_START)
        assertThat(problem("2026-12-19T09:00", EndChoice.At(at("2026-12-21T09:00"))))
            .isEqualTo(EditProblem.END_IN_FUTURE)
        assertThat(problem("2026-12-19T09:00", EndChoice.At(at("2026-12-19T17:00")))).isNull()
        val short = ShiftEdit(null, at("2026-12-19T09:00"), EndChoice.At(at("2026-12-19T09:30")), "")
        assertThat(short.copy(breakMinutes = 30).problem(now)).isEqualTo(EditProblem.BREAK_TOO_LONG)
        assertThat(short.copy(breakMinutes = 15).problem(now)).isNull()
    }
}
