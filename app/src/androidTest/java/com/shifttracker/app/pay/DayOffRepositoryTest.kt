package com.shifttracker.app.pay

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.shifttracker.app.R
import com.shifttracker.app.container
import com.shifttracker.app.domain.PayRules
import com.shifttracker.app.domain.ScheduleCalendar
import com.shifttracker.app.export.ExportFormat
import com.shifttracker.app.export.Period
import com.shifttracker.app.model.DayOffKind
import com.shifttracker.app.model.PlannedShift
import com.shifttracker.app.model.Schedule
import com.shifttracker.app.model.Shift
import com.shifttracker.app.model.ShiftTime
import com.shifttracker.app.model.Workplace
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import java.util.zip.ZipInputStream

/** Days off, and what they do to the schedule and to pay. Deletes the app's data. */
@RunWith(AndroidJUnit4::class)
class DayOffRepositoryTest {
    private val app = ApplicationProvider.getApplicationContext<Context>().container
    private val zone = ZoneId.systemDefault()
    private val monday = LocalDate.now().plusWeeks(1).with(TemporalAdjusters.next(DayOfWeek.MONDAY))

    @Before
    @After
    fun erase() = runBlocking { app.eraser.eraseEverything() }

    private suspend fun workplace() = app.database.workplaces()
        .insert(Workplace(name = "Cafe", latitude = 1.0, longitude = 2.0, hourlyRate = 10_000))

    private suspend fun shiftDays(): List<LocalDate> = ScheduleCalendar.between(
        app.database.weeklyShifts(), app.database.plannedShifts().all(), monday, monday.plusDays(6), zone,
    ).map { it.date }

    @Test
    fun a_vacation_hides_weekly_shifts_until_it_is_deleted_and_removes_single_ones() = runBlocking<Unit> {
        val place = workplace()
        app.database.schedules().insert(
            Schedule(
                workplaceId = place, days = setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY),
                startTime = LocalTime.of(9, 0), endTime = LocalTime.of(15, 0),
            ),
        )
        app.plans.save(PlannedShift(workplaceId = place, date = monday.plusDays(4), startTime = LocalTime.of(9, 0), endTime = LocalTime.of(12, 0)))

        val plan = app.daysOff.plan(monday, monday.plusDays(6))
        assertThat(plan.days).containsExactly(monday, monday.plusDays(2), monday.plusDays(4)).inOrder()
        assertThat(plan.usualMinutes).isEqualTo(360)
        assertThat(plan.usualWorkplaceId).isEqualTo(place)
        assertThat(plan.shiftsToRemove).hasSize(1)

        app.daysOff.add(plan.days, DayOffKind.VACATION, 360, place)
        assertThat(shiftDays()).isEmpty()
        // The rule itself is untouched.
        assertThat(app.database.schedules().all().single().skippedDates).isEmpty()

        val together = app.daysOff.together(app.database.daysOff().all().first())
        assertThat(together).hasSize(3)
        app.daysOff.delete(together)
        assertThat(shiftDays()).containsExactly(monday, monday.plusDays(2)).inOrder()
    }

    @Test
    fun exports_list_days_off_and_name_their_pay_only_if_asked_to() = runBlocking<Unit> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        app.pay.setStandardRate(12_340, keepEarlierPay = true)
        app.daysOff.add(listOf(LocalDate.now()), DayOffKind.SICK, 480, null)
        // Still to come, so it is not part of the history.
        app.daysOff.add(listOf(LocalDate.now().plusDays(1)), DayOffKind.VACATION, 480, null)
        suspend fun content(format: ExportFormat, withPay: Boolean): String {
            val file = app.exporter.fileToShare(format, Period.ALL, null, withPay)
            val bytes = checkNotNull(context.contentResolver.openInputStream(file)).use { it.readBytes() }
            if (format != ExportFormat.EXCEL) return bytes.decodeToString()
            val zip = ZipInputStream(bytes.inputStream())
            return generateSequence { zip.nextEntry }.map { zip.readBytes().decodeToString() }.joinToString()
        }
        for (format in listOf(ExportFormat.EXCEL, ExportFormat.JSON)) {
            // 8 hours at 12.34.
            assertThat(content(format, true)).contains("98.72")
            assertThat(content(format, false)).doesNotContain("98.72")
            assertThat(content(format, false)).doesNotContain("12.34")
        }
        assertThat(content(ExportFormat.EXCEL, false)).contains(context.getString(R.string.off_sick))
        assertThat(content(ExportFormat.EXCEL, false)).doesNotContain(context.getString(R.string.off_vacation))
        assertThat(content(ExportFormat.PDF, true)).startsWith("%PDF")
    }

    @Test
    fun a_recorded_shift_on_a_day_off_is_pointed_out() = runBlocking<Unit> {
        val yesterday = LocalDate.now().minusDays(1)
        val start = yesterday.atTime(9, 0).atZone(zone).toInstant()
        app.database.shifts().insert(
            Shift(
                workplaceId = null, workplaceName = null, zone = zone, activeSlot = null,
                start = ShiftTime.manual(start), end = ShiftTime.manual(start.plusSeconds(3600)),
            ),
        )
        assertThat(app.daysOff.plan(yesterday, yesterday).workedDays).isEqualTo(1)
        assertThat(app.daysOff.plan(monday, monday).workedDays).isEqualTo(0)
    }

    @Test
    fun there_is_one_entry_a_day_and_the_latest_wins() = runBlocking<Unit> {
        app.daysOff.add(listOf(monday, monday.plusDays(1)), DayOffKind.VACATION, 480, null)
        app.daysOff.add(listOf(monday), DayOffKind.SICK, 240, null)
        val (first, second) = app.database.daysOff().all().sortedBy { it.date }
        assertThat(first.kind).isEqualTo(DayOffKind.SICK)
        app.daysOff.update(second.copy(date = monday))
        assertThat(app.database.daysOff().all().single().kind).isEqualTo(DayOffKind.VACATION)
    }

    @Test
    fun a_day_off_outlives_its_workplace_with_name_and_pay() = runBlocking<Unit> {
        val place = workplace()
        app.daysOff.add(listOf(LocalDate.now().minusDays(3)), DayOffKind.HOLIDAY, 480, place)
        app.workplaces.delete(place)
        val day = app.database.daysOff().all().single()
        assertThat(day.workplaceId).isNull()
        assertThat(day.workplaceName).isEqualTo("Cafe")
        assertThat(app.pay.currentRates().payOf(day)).isEqualTo(80_000)
    }

    @Test
    fun new_extra_pay_rules_leave_earlier_shifts_alone_only_if_asked_to() = runBlocking<Unit> {
        app.pay.setStandardRate(10_000, keepEarlierPay = true)
        val start = Instant.parse("2026-12-06T10:00:00Z")
        app.database.shifts().insert(
            Shift(
                workplaceId = null, workplaceName = null, zone = ZoneId.of("UTC"), activeSlot = null,
                start = ShiftTime.manual(start), end = ShiftTime.manual(start.plusSeconds(4 * 3600)),
            ),
        )
        suspend fun pay() = app.pay.currentRates().payOf(app.database.shifts().all().single(), Instant.now())
        val sunday = PayRules(sundayPercent = 50_000)

        app.pay.setRules(sunday, keepEarlierPay = true)
        assertThat(pay()).isEqualTo(40_000)

        app.eraser.eraseEverything()
        assertThat(app.pay.currentRates().rules).isEqualTo(PayRules.OFF)
        app.pay.setStandardRate(10_000, keepEarlierPay = true)
        app.database.shifts().insert(
            Shift(
                workplaceId = null, workplaceName = null, zone = ZoneId.of("UTC"), activeSlot = null,
                start = ShiftTime.manual(start), end = ShiftTime.manual(start.plusSeconds(4 * 3600)),
            ),
        )
        app.pay.setRules(sunday, keepEarlierPay = false)
        assertThat(pay()).isEqualTo(60_000)
    }
}
