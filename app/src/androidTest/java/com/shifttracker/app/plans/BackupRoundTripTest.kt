package com.shifttracker.app.plans

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.shifttracker.app.container
import com.shifttracker.app.domain.PayPeriod
import com.shifttracker.app.domain.PayPeriodKind
import com.shifttracker.app.domain.PayRules
import com.shifttracker.app.model.ChangeKind
import com.shifttracker.app.model.DayOffKind
import com.shifttracker.app.model.Schedule
import com.shifttracker.app.model.Shift
import com.shifttracker.app.model.ShiftChange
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
import kotlin.random.Random

/** Years of work, lost phone, new phone. Deletes the app's data. */
@RunWith(AndroidJUnit4::class)
class BackupRoundTripTest {
    private val app = ApplicationProvider.getApplicationContext<Context>().container

    @Before
    @After
    fun erase() = runBlocking { app.eraser.eraseEverything() }

    private suspend fun fill(count: Int) {
        val random = Random(7)
        app.pay.setStandardRate(12_340, keepEarlierPay = true)
        app.pay.setRules(PayRules(nightPercent = 25_000, sundayPercent = 50_000, overtimePercent = 12_500), true)
        app.pay.setPeriod(PayPeriod(PayPeriodKind.MONTH, LocalDate.of(2026, 1, 16)))
        val places = List(3) {
            app.database.workplaces().insert(
                Workplace(name = "Place $it", latitude = 10.0 + it, longitude = 20.0, hourlyRate = 15_000L.takeIf { _ -> it == 1 }),
            )
        }
        app.database.schedules().insert(
            Schedule(workplaceId = places[0], days = setOf(DayOfWeek.MONDAY), startTime = LocalTime.of(9, 0), endTime = LocalTime.of(17, 0)),
        )
        app.daysOff.add(List(5) { LocalDate.of(2026, 3, 2).plusDays(it.toLong()) }, DayOffKind.VACATION, 480, places[1])
        app.daysOff.add(listOf(LocalDate.of(2026, 4, 1)), DayOffKind.SICK, 0, null)
        repeat(count) { index ->
            val start = Instant.parse("2020-01-01T08:00:00Z").plusSeconds(index * 43_200L)
            val place = random.nextInt(4)
            val id = app.database.shifts().insert(
                Shift(
                    workplaceId = places.getOrNull(place),
                    workplaceName = if (place < 3) "Place $place" else "Closed \"down\" ü",
                    zone = ZoneId.of("Europe/Berlin"),
                    start = ShiftTime.manual(start),
                    end = if (index % 50 == 0) null else ShiftTime.manual(start.plusSeconds(random.nextLong(60, 40_000))),
                    activeSlot = null,
                    notes = if (index % 10 == 0) "note, \"$index\"\nsecond line" else "",
                    breakMinutes = random.nextInt(0, 60),
                    extraPercent = if (index % 7 == 0) 25_000 else null,
                    extraAmount = if (index % 7 == 1) 5_000 else null,
                ),
            )
            if (index % 20 == 0) {
                app.database.shifts().insertChanges(
                    listOf(ShiftChange(shiftId = id, changedAt = start, kind = ChangeKind.NOTES, oldValue = "a", newValue = "b")),
                )
            }
        }
    }

    private suspend fun snapshot(): List<Any?> {
        val names = app.database.workplaces().all().associate { it.id to it.name }
        val rates = app.pay.currentRates()
        val changes = app.database.shifts().allChanges().groupBy { it.shiftId }
        return app.database.shifts().all().sortedBy { it.start.at }.map { shift ->
            listOf(
                shift.copy(id = 0, workplaceId = null, hourlyRate = null, payRules = null), names[shift.workplaceId],
                rates.payOf(shift, Instant.EPOCH), changes[shift.id].orEmpty().map { it.copy(id = 0, shiftId = 0) },
            )
        }
    }

    private suspend fun daysOff(): List<Any?> {
        val rates = app.pay.currentRates()
        return app.database.daysOff().all().sortedBy { it.date }
            .map { listOf(it.date, it.kind, it.paidMinutes, it.workplaceName, rates.payOf(it)) }
    }

    @Test
    fun six_years_of_shifts_come_back_exactly_and_only_once() = runBlocking<Unit> {
        fill(4_000)
        val before = snapshot()
        val daysOff = daysOff()
        val rates = app.pay.currentRates()
        val text = app.planTransfer.text(withShifts = true)
        app.eraser.eraseEverything()
        assertThat(app.database.shifts().all()).isEmpty()

        repeat(2) { app.planTransfer.import(PlanFile.read(text)) }

        assertThat(snapshot()).isEqualTo(before)
        assertThat(daysOff()).isEqualTo(daysOff)
        assertThat(daysOff).hasSize(6)
        assertThat(app.pay.currentRates().rules).isEqualTo(rates.rules)
        assertThat(app.pay.currentRates().period).isEqualTo(rates.period)
        assertThat(app.database.workplaces().all()).hasSize(3)
        assertThat(app.database.schedules().all()).hasSize(1)
    }

    @Test
    fun a_shift_that_is_running_during_a_restore_goes_on() = runBlocking<Unit> {
        fill(5)
        val text = app.planTransfer.text(withShifts = true)
        app.eraser.eraseEverything()
        val running = checkNotNull(app.engine.clockIn(null))
        app.planTransfer.import(PlanFile.read(text))
        assertThat(app.database.shifts().active()?.id).isEqualTo(running.id)
        assertThat(app.database.shifts().all()).hasSize(6)
    }
}
