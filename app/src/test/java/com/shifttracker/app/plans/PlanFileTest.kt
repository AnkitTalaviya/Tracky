package com.shifttracker.app.plans

import com.google.common.truth.Truth.assertThat
import com.shifttracker.app.domain.BackupInfo
import com.shifttracker.app.domain.PaySettings
import com.shifttracker.app.model.ChangeKind
import com.shifttracker.app.model.PlannedShift
import com.shifttracker.app.model.ReminderKind
import com.shifttracker.app.model.Schedule
import com.shifttracker.app.model.Shift
import com.shifttracker.app.model.ShiftChange
import com.shifttracker.app.model.ShiftTime
import com.shifttracker.app.model.TimeSource
import com.shifttracker.app.model.Workplace
import org.junit.Assert.assertThrows
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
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
                firstDate = LocalDate.of(2027, 1, 1),
                lastDate = LocalDate.of(2027, 1, 31),
                skippedDates = setOf(LocalDate.of(2027, 1, 8)),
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

    private val backup = contents.copy(
        shifts = listOf(
            SavedShift(
                Shift(
                    workplaceId = 4,
                    workplaceName = "Café",
                    zone = ZoneId.of("Europe/Berlin"),
                    start = ShiftTime(
                        at = Instant.parse("2026-12-07T08:00:00Z"),
                        source = TimeSource.AUTOMATIC,
                        detectedAt = Instant.parse("2026-12-07T07:58:12.345Z"),
                        receivedAt = Instant.parse("2026-12-07T08:01:00Z"),
                        needsReview = true,
                    ),
                    end = ShiftTime.manual(Instant.parse("2026-12-07T16:30:00Z")),
                    activeSlot = null,
                    scheduledEnd = Instant.parse("2026-12-07T16:00:00Z"),
                    notes = "Late",
                    hourlyRate = 15_125,
                    breakMinutes = 30,
                    extraPercent = 12_500,
                ),
                listOf(
                    ShiftChange(
                        shiftId = 0,
                        changedAt = Instant.parse("2026-12-08T08:00:00Z"),
                        kind = ChangeKind.END,
                        newValue = "2026-12-07T16:30:00Z",
                    ),
                ),
            ),
            SavedShift(
                Shift(
                    workplaceId = null,
                    workplaceName = "Closed down",
                    zone = ZoneId.of("UTC"),
                    start = ShiftTime.manual(Instant.parse("2026-12-06T08:00:00Z")),
                    end = null,
                    activeSlot = null,
                    extraAmount = 20_000,
                ),
                emptyList(),
            ),
        ),
    )

    @Test
    fun `a backup keeps every detail of the shifts`() {
        val text = PlanFile.write(backup, Instant.parse("2026-12-28T10:00:00Z"))
        assertThat(PlanFile.read(text)).isEqualTo(backup)
        val changes = listOf(
            "shift-tracker-backup" to "shift-tracker-plan",
            "Europe/Berlin" to "Europe/Nowhere",
            "2026-12-07T16:30:00Z" to "2026-12-07T06:30:00Z",
            "2026-12-08T08:00:00Z" to "+9999-12-08T08:00:00Z",
            "\"breakMinutes\": 30" to "\"breakMinutes\": -30",
            "\"automatic\"" to "\"guessed\"",
        )
        for ((old, new) in changes) {
            assertThat(text).contains(old)
            assertThrows(old, PlanFileException::class.java) { PlanFile.read(text.replace(old, new)) }
        }
    }

    @Test
    fun `a reminder to back up comes once a month and only for new shifts`() {
        val shift = backup.shifts!!.first().shift
        fun day(day: Long) = shift.start.at.plusSeconds(day * 86_400)
        val shifts = List(3) { shift.copy(start = ShiftTime.manual(day(it.toLong()))) }
        val never = BackupInfo(null, null)
        assertThat(never.isDue(shifts, day(29))).isFalse()
        assertThat(never.isDue(shifts, day(30))).isTrue()
        assertThat(never.isDue(shifts.take(2), day(30))).isFalse()
        assertThat(BackupInfo(null, day(30)).isDue(shifts, day(59))).isFalse()
        assertThat(BackupInfo(null, day(30)).isDue(shifts, day(60))).isTrue()
        assertThat(BackupInfo(day(10), null).isDue(shifts, day(90))).isFalse()
        assertThat(BackupInfo(day(-1), null).isDue(shifts, day(29))).isTrue()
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
