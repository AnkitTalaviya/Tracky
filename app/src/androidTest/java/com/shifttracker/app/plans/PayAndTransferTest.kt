package com.shifttracker.app.plans

import android.content.Context
import android.graphics.pdf.PdfRenderer
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.shifttracker.app.container
import com.shifttracker.app.domain.EndChoice
import com.shifttracker.app.domain.ShiftEdit
import com.shifttracker.app.export.ExportFormat
import com.shifttracker.app.export.Period
import com.shifttracker.app.model.PlannedShift
import com.shifttracker.app.model.Schedule
import com.shifttracker.app.model.Appearance
import com.shifttracker.app.model.Workplace
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.util.Currency
import java.util.zip.ZipInputStream

/** Uses the app's real container. Deletes the app's data. */
@RunWith(AndroidJUnit4::class)
class PayAndTransferTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val app = context.container
    private val start = Instant.parse("2026-12-07T08:00:00Z")

    @Before
    @After
    fun erase() = runBlocking { app.eraser.eraseEverything() }

    private suspend fun addShift(workplaceId: Long?, day: Long = 0, rate: Long? = null) {
        val from = start.plusSeconds(day * 86_400)
        val shift = app.engine.addShift(
            ShiftEdit(workplaceId, from, EndChoice.At(from.plusSeconds(3_600)), "note $day"),
        )
        // As kept from before a raise.
        if (rate != null) app.database.shifts().update(shift.copy(hourlyRate = rate))
    }

    /** Oldest first, for one hour each. */
    private suspend fun pays(): List<Long?> {
        val rates = app.pay.currentRates()
        return app.database.shifts().all().reversed().map { rates.payOf(it, Instant.now()) }
    }

    @Test
    fun a_raise_leaves_earlier_pay_alone_and_a_correction_does_not() = runBlocking {
        app.pay.setCurrency(Currency.getInstance("EUR"))
        addShift(null)
        addShift(null, day = 1, rate = 50_000)
        assertThat(pays()).containsExactly(null, 50_000L).inOrder()

        // The first rate ever also applies to what was recorded before.
        app.pay.setStandardRate(10_000, keepEarlierPay = true)
        assertThat(pays()).containsExactly(10_000L, 50_000L).inOrder()
        app.pay.setStandardRate(11_000, keepEarlierPay = false)
        assertThat(pays()).containsExactly(11_000L, 50_000L).inOrder()
        app.pay.setStandardRate(12_000, keepEarlierPay = true)
        addShift(null, day = 2)
        assertThat(pays()).containsExactly(11_000L, 50_000L, 12_000L).inOrder()
    }

    @Test
    fun deleting_a_workplace_does_not_change_what_was_earned_there() = runBlocking {
        app.pay.setStandardRate(10_000, keepEarlierPay = true)
        val id = app.workplaces.save(Workplace(name = "Bar", latitude = 1.0, longitude = 1.0), null)
        addShift(id)
        app.workplaces.save(checkNotNull(app.workplaces.workplace(id)).copy(hourlyRate = 20_000), null)
        addShift(id, day = 1)
        app.workplaces.delete(id)
        assertThat(pays()).containsExactly(10_000L, 20_000L).inOrder()
    }

    @Test
    fun a_plan_file_restores_everything_and_a_second_import_adds_nothing() = runBlocking {
        val id = app.workplaces.save(
            Workplace(name = "Bar", latitude = 1.0, longitude = 2.0, hourlyRate = 20_000),
            null,
        )
        app.workplaces.saveSchedule(
            Schedule(
                workplaceId = id,
                days = setOf(DayOfWeek.MONDAY),
                startTime = LocalTime.of(9, 0),
                endTime = LocalTime.of(17, 0),
            ),
        )
        val tomorrow = LocalDate.now().plusDays(1)
        val plan = PlannedShift(
            workplaceId = id,
            date = tomorrow,
            startTime = LocalTime.of(9, 0),
            endTime = LocalTime.of(17, 0),
        )
        app.plans.save(plan)
        app.plans.save(plan.copy(date = tomorrow.minusDays(9)))
        app.pay.setCurrency(Currency.getInstance("JPY"))
        app.pay.setStandardRate(1_000_000, keepEarlierPay = true)
        val file = PlanFile.read(app.planTransfer.text())
        app.eraser.eraseEverything()
        // IDs differ on the other phone.
        app.workplaces.save(Workplace(name = "Other", latitude = 5.0, longitude = 5.0), null)

        val preview = app.planTransfer.preview(file)
        assertThat(listOf(preview.newWorkplaces, preview.newSchedules, preview.newPlanned))
            .containsExactly(1, 1, 1)
        app.planTransfer.import(file)

        val bar = app.database.workplaces().all().single { it.name == "Bar" }
        assertThat(bar.hourlyRate).isEqualTo(20_000)
        assertThat(app.database.schedules().all().single().workplaceId).isEqualTo(bar.id)
        assertThat(app.database.plannedShifts().all().single().workplaceId).isEqualTo(bar.id)
        assertThat(app.settings.pay.first().currency.currencyCode).isEqualTo("JPY")
        assertThat(app.settings.pay.first().hourlyRate).isEqualTo(1_000_000)

        val again = app.planTransfer.preview(file)
        assertThat(again.newWorkplaces + again.newSchedules + again.newPlanned).isEqualTo(0)
        app.planTransfer.import(file)
        assertThat(app.database.workplaces().all()).hasSize(2)
        assertThat(app.database.schedules().all()).hasSize(1)
    }

    @Test
    fun a_single_day_can_leave_a_weekly_shift_and_come_back() = runBlocking {
        val bar = app.workplaces.save(Workplace(name = "Bar", latitude = 1.0, longitude = 1.0), null)
        val day = LocalDate.of(2027, 1, 4)
        val id = app.workplaces.saveSchedule(
            Schedule(
                workplaceId = bar,
                days = setOf(DayOfWeek.MONDAY),
                startTime = LocalTime.of(9, 0),
                endTime = LocalTime.of(17, 0),
                firstDate = day,
                lastDate = LocalDate.of(2027, 1, 31),
            ),
        )
        app.workplaces.setSkipped(id, day, true)
        app.workplaces.setSkipped(id, day.plusWeeks(1), true)
        app.workplaces.setSkipped(id, day.plusWeeks(1), false)
        val saved = checkNotNull(app.workplaces.schedule(id))
        assertThat(saved.skippedDates).containsExactly(day)
        assertThat(listOf(day, day.plusWeeks(1), day.plusWeeks(4)).map(saved::startsOn))
            .containsExactly(false, true, false).inOrder()
    }

    @Test
    fun the_colours_follow_the_phone_until_the_user_chooses() = runBlocking {
        assertThat(app.settings.appearance.first()).isEqualTo(Appearance.SYSTEM)
        app.settings.setAppearance(Appearance.LIGHT)
        assertThat(app.settings.appearance.first()).isEqualTo(Appearance.LIGHT)
    }

    @Test
    fun a_backup_brings_back_every_shift_and_its_pay() = runBlocking {
        app.pay.setStandardRate(10_000, keepEarlierPay = true)
        val id = app.workplaces.save(Workplace(name = "Bar", latitude = 1.0, longitude = 1.0), null)
        addShift(id)
        addShift(null, day = 1, rate = 50_000)
        val first = app.database.shifts().all().last()
        app.engine.updateShift(
            first.id,
            ShiftEdit(id, start, EndChoice.At(start.plusSeconds(7_200)), "changed", 30, 50_000),
        )
        val pays = pays()
        app.engine.clockIn(id)
        val backup = PlanFile.read(app.planTransfer.text(withShifts = true))
        // The running shift is not finished, so it is not part of a backup.
        assertThat(backup.shifts).hasSize(2)
        app.eraser.eraseEverything()

        // The other phone has its own rate and another place with another ID.
        app.pay.setStandardRate(99_000, keepEarlierPay = true)
        app.workplaces.save(Workplace(name = "Other", latitude = 5.0, longitude = 5.0), null)
        assertThat(app.planTransfer.preview(backup).newShifts).isEqualTo(2)
        app.planTransfer.import(backup)

        assertThat(pays()).isEqualTo(pays)
        val restored = app.database.shifts().all().last()
        val bar = app.database.workplaces().all().single { it.name == "Bar" }
        assertThat(restored.workplaceId).isEqualTo(bar.id)
        assertThat(restored.notes).isEqualTo("changed")
        assertThat(restored.breakMinutes).isEqualTo(30)
        assertThat(app.database.shifts().changesOf(restored.id)).isNotEmpty()

        // Neither a second import nor one after a correction doubles a shift.
        assertThat(app.planTransfer.preview(backup).newShifts).isEqualTo(0)
        app.engine.updateShift(
            restored.id,
            ShiftEdit(bar.id, start, EndChoice.At(start.plusSeconds(9_000)), ""),
        )
        app.planTransfer.import(backup)
        assertThat(app.database.shifts().all()).hasSize(2)
    }

    @Test
    fun editing_a_shift_keeps_its_rate_unless_asked_and_adds_extra_pay() = runBlocking {
        app.pay.setStandardRate(10_000, keepEarlierPay = true)
        addShift(null, rate = 8_000)
        val id = app.database.shifts().all().single().id
        val edit = ShiftEdit(null, start, EndChoice.At(start.plusSeconds(3_600)), "", 30, 50_000)
        app.engine.updateShift(id, edit)
        // Half an hour at 8.00, and half of that on top.
        assertThat(pays()).containsExactly(6_000L)
        app.engine.updateShift(id, edit.copy(useCurrentRate = true))
        assertThat(pays()).containsExactly(7_500L).inOrder()
    }

    @Test
    fun an_export_can_cover_a_single_workplace() = runBlocking {
        val id = app.workplaces.save(Workplace(name = "Bar", latitude = 1.0, longitude = 1.0), null)
        addShift(id)
        addShift(null, day = 1)
        val report = app.exporter.report(Period.ALL, "id:$id")
        assertThat(report.shifts.single().shift.workplaceName).isEqualTo("Bar")
        assertThat(report.placeName).isEqualTo("Bar")
        assertThat(app.exporter.report(Period.ALL).shifts).hasSize(2)
    }

    @Test
    fun pay_is_left_out_of_a_workbook_unless_asked_for() = runBlocking {
        app.pay.setStandardRate(12_340, keepEarlierPay = true)
        addShift(null)
        suspend fun sheets(includesPay: Boolean): String {
            val file = app.exporter.fileToShare(ExportFormat.EXCEL, includesPay = includesPay)
            val zip = ZipInputStream(context.contentResolver.openInputStream(file)!!)
            return zip.use {
                generateSequence { it.nextEntry }.joinToString { _ -> it.readBytes().decodeToString() }
            }
        }
        assertThat(sheets(includesPay = true)).contains("12.34")
        assertThat(sheets(includesPay = false)).doesNotContain("12.34")
        assertThat(app.exporter.report(Period.ALL).pay).isNull()
        assertThat(app.exporter.report(Period.ALL, includesPay = true).pay).isEqualTo(12_340)
    }

    @Test
    fun every_format_can_be_shared_and_covers_only_the_period() = runBlocking {
        app.pay.setStandardRate(10_000, keepEarlierPay = true)
        repeat(60) { addShift(null, day = it - 60L) }
        val first = LocalDate.of(2026, 11, 1)
        val period = Period(first, first.plusDays(29))
        assertThat(app.exporter.report(period).shifts).hasSize(30)

        for (format in ExportFormat.entries) {
            for (includesPay in listOf(false, true)) {
                val file = app.exporter.fileToShare(format, period, includesPay = includesPay)
                val size = context.contentResolver.openInputStream(file)!!.use { it.readBytes().size }
                assertThat(size).isGreaterThan(100)
            }
        }
        val pdf = app.exporter.fileToShare(ExportFormat.PDF)
        context.contentResolver.openFileDescriptor(pdf, "r")!!.use { descriptor ->
            PdfRenderer(descriptor).use { assertThat(it.pageCount).isGreaterThan(1) }
        }
    }
}
