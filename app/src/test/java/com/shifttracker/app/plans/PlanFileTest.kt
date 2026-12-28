package com.shifttracker.app.plans

import com.google.common.truth.Truth.assertThat
import com.shifttracker.app.domain.PaySettings
import com.shifttracker.app.model.PlannedShift
import com.shifttracker.app.model.ReminderKind
import com.shifttracker.app.model.Schedule
import com.shifttracker.app.model.Workplace
import org.junit.Assert.assertThrows
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.util.Currency

class PlanFileTest {
    private val contents = PlanContents(
        pay = PaySettings(15_500, Currency.getInstance("EUR")),
        workplaces = listOf(Workplace(4, "Café \"Süd\"", 52.52, 13.4, 200, hourlyRate = 20_000)),
        schedules = listOf(
            Schedule(
                workplaceId = 4,
                days = setOf(DayOfWeek.MONDAY, DayOfWeek.FRIDAY),
                startTime = LocalTime.of(22, 0),
                endTime = LocalTime.of(6, 0),
                windowAfterMinutes = 30,
            ),
        ),
        planned = listOf(
            PlannedShift(
                workplaceId = null,
                date = LocalDate.of(2027, 1, 2),
                startTime = LocalTime.of(9, 0),
                endTime = LocalTime.of(13, 30),
                notes = "Stocktaking",
                reminderMinutes = 90,
                reminderKind = ReminderKind.ALARM,
            ),
        ),
    )
    private val text = PlanFile.write(contents, Instant.parse("2026-12-28T10:00:00Z"))

    @Test
    fun `reading a written file gives the same contents`() {
        assertThat(PlanFile.read(text)).isEqualTo(contents)
        assertThat(PlanFile.read("\uFEFF" + text)).isEqualTo(contents)
    }

    @Test
    fun `a file with one bad value is refused`() {
        val changes = listOf(
            "shift-tracker-plan" to "something-else",
            "\"version\": 1" to "\"version\": 2",
            "52.52" to "152.52",
            "\"15.5\"" to "\"-15.5\"",
            "\"EUR\"" to "\"EURO\"",
            "\"monday\"" to "\"someday\"",
            "\"22:00\"" to "\"25:00\"",
            "2027-01-02" to "2027-02-30",
            "\"alarm\"" to "\"siren\"",
            "\"reminderMinutes\": 90" to "\"reminderMinutes\": -1",
            "\"radiusMeters\": 200" to "\"radiusMeters\": 5",
            "\"id\": 4" to "\"id\": 5",
        )
        for ((old, new) in changes) {
            assertThat(text).contains(old)
            assertThrows(old, PlanFileException::class.java) { PlanFile.read(text.replace(old, new)) }
        }
        for (other in listOf("", "hello", "[]", "{}", "{\"shifts\": []}", text.dropLast(20))) {
            assertThrows(PlanFileException::class.java) { PlanFile.read(other) }
        }
    }
}
