package com.shifttracker.app.ui.schedule

import com.google.common.truth.Truth.assertThat
import com.shifttracker.app.model.Schedule
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalTime

class WeekOverviewTest {

    private fun spans(day: DayOfWeek, start: String, end: String) = spansOn(
        day,
        listOf(
            Schedule(
                workplaceId = 1,
                days = setOf(DayOfWeek.SUNDAY),
                startTime = LocalTime.parse(start),
                endTime = LocalTime.parse(end),
            ),
        ),
    ).map { it.from to it.to }

    @Test
    fun `a day shift is drawn on its day only`() {
        assertThat(spans(DayOfWeek.SUNDAY, "06:00", "12:00")).containsExactly(0.25f to 0.5f)
        assertThat(spans(DayOfWeek.MONDAY, "06:00", "12:00")).isEmpty()
    }

    @Test
    fun `a night shift continues on the next day, also across the week`() {
        assertThat(spans(DayOfWeek.SUNDAY, "18:00", "06:00")).containsExactly(0.75f to 1f)
        assertThat(spans(DayOfWeek.MONDAY, "18:00", "06:00")).containsExactly(0f to 0.25f)
    }

    @Test
    fun `a shift until midnight leaves nothing on the next day`() {
        assertThat(spans(DayOfWeek.SUNDAY, "18:00", "00:00")).containsExactly(0.75f to 1f)
        assertThat(spans(DayOfWeek.MONDAY, "18:00", "00:00")).isEmpty()
    }
}
