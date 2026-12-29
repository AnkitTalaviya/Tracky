package com.shifttracker.app.domain

import com.google.common.truth.Truth.assertThat
import com.shifttracker.app.model.PlannedShift
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset

class SharedPlanTest {
    private val now = Instant.parse("2027-01-04T12:00:00Z")

    private fun shift(date: String, workplaceId: Long?) = ScheduleCalendar.occurrence(
        PlannedShift(
            workplaceId = workplaceId,
            date = LocalDate.parse(date),
            startTime = LocalTime.of(9, 0),
            endTime = LocalTime.of(17, 0),
            notes = "secret",
        ),
        ZoneOffset.UTC,
    )

    @Test
    fun `shares coming shifts with name and workplace only`() {
        val shared = SharedPlan.mine(
            listOf(shift("2027-01-04", 1), shift("2027-01-05", 1), shift("2027-01-06", null)),
            now,
        ) { SharedPlan.title("Sam", mapOf(1L to "Cafe")[it]) }
        assertThat(shared).containsExactly(
            SharedEvent("Sam · Cafe", Instant.parse("2027-01-05T09:00:00Z"), Instant.parse("2027-01-05T17:00:00Z")),
            SharedEvent("Sam", Instant.parse("2027-01-06T09:00:00Z"), Instant.parse("2027-01-06T17:00:00Z")),
        ).inOrder()
        assertThat(shared.map { SharedPlan.nameIn(it.title) }.distinct()).containsExactly("Sam")
    }

    @Test
    fun `writes only what is different`() {
        val kept = SharedEvent("Sam", now, now.plusSeconds(60))
        val moved = SharedEvent("Sam", now.plusSeconds(600), now.plusSeconds(660))
        val gone = SharedEvent("Sam", now.plusSeconds(300), now.plusSeconds(360))
        val changes = SharedPlan.changes(mapOf(1L to kept, 2L to gone, 3L to kept), listOf(kept, moved))
        assertThat(changes.add).containsExactly(moved)
        // The third is a copy of the first.
        assertThat(changes.remove).containsExactly(2L, 3L)
        assertThat(SharedPlan.changes(mapOf(1L to kept), listOf(kept)).run { add + remove }).isEmpty()
    }
}
