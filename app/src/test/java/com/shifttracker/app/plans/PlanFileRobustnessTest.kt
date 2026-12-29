package com.shifttracker.app.plans

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.shifttracker.app.domain.PayRates
import com.shifttracker.app.domain.PayPeriod
import com.shifttracker.app.domain.PayPeriodKind
import com.shifttracker.app.domain.PayRules
import com.shifttracker.app.domain.PaySettings
import com.shifttracker.app.domain.Plans
import com.shifttracker.app.domain.ScheduleCalendar
import com.shifttracker.app.model.DayOff
import com.shifttracker.app.model.DayOffKind
import com.shifttracker.app.model.PlannedShift
import com.shifttracker.app.model.ReminderKind
import com.shifttracker.app.model.Schedule
import com.shifttracker.app.model.Shift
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
import kotlin.random.Random

/** A backup can come from anywhere. No file may crash the app, and none it wrote may be refused. */
class PlanFileRobustnessTest {
    private val now = Instant.parse("2026-12-28T10:00:00Z")
    private val zones = listOf("Europe/Berlin", "Asia/Kolkata", "America/New_York", "UTC").map(ZoneId::of)

    private fun Random.text(longest: Int) = List(nextInt(longest)) {
        "ab ,;\"'\\\n\t<>&{}[]:·€ü😀\u0000=+-@".let { all -> all[nextInt(all.length)] }
    }.joinToString("").let { if (it.isNotEmpty() && it.any(Char::isSurrogate)) it.filterNot(Char::isSurrogate) else it }

    private fun Random.time() = LocalTime.of(nextInt(24), nextInt(60))
    private fun Random.date() = LocalDate.of(2026, 12, 1).plusDays(nextLong(400))

    private fun Random.contents(): PlanContents {
        val places = List(nextInt(1, 5)) {
            Workplace(
                id = it + 1L,
                name = "Place $it",
                latitude = nextDouble(-90.0, 90.0),
                longitude = nextDouble(-180.0, 180.0),
                hourlyRate = if (nextBoolean()) nextLong(1, 10_000_000_000) else null,
            )
        }
        fun place() = places.random(this).id.takeIf { nextInt(4) > 0 }
        return PlanContents(
            pay = PaySettings(
                if (nextBoolean()) nextLong(1, 100_000) else null,
                Currency.getInstance(listOf("EUR", "INR", "JPY", "KWD").random(this)),
                PayRules(
                    sundayPercent = if (nextBoolean()) nextLong(1, 1_000_000) else null,
                    overtimePercent = if (nextBoolean()) nextLong(1, 1_000_000) else null,
                ),
                PayPeriod(PayPeriodKind.entries.random(this), date()),
            ),
            daysOff = List(nextInt(5)) { date() }.distinct().map {
                DayOff(
                    date = it, kind = DayOffKind.entries.random(this), paidMinutes = nextInt(1441),
                    workplaceId = place(), workplaceName = null, batch = nextLong(1, 1000),
                )
            },
            workplaces = places,
            schedules = List(nextInt(5)) {
                Schedule(
                    workplaceId = places.random(this).id,
                    days = DayOfWeek.entries.shuffled(this).take(nextInt(1, 8)).toSet(),
                    startTime = time(),
                    endTime = time(),
                    windowAfterMinutes = if (nextBoolean()) nextInt(1440) else null,
                    firstDate = if (nextBoolean()) date() else null,
                    lastDate = if (nextBoolean()) date() else null,
                    skippedDates = List(nextInt(4)) { date() }.toSet(),
                )
            },
            planned = List(nextInt(5)) {
                PlannedShift(
                    workplaceId = place(),
                    date = date(),
                    startTime = time(),
                    endTime = time(),
                    notes = text(30),
                    reminderMinutes = if (nextBoolean()) nextInt(10_000) else null,
                    reminderKind = ReminderKind.entries.random(this),
                )
            },
            shifts = List(nextInt(20)) {
                val start = Instant.ofEpochMilli(nextLong(1_700_000_000_000, 1_800_000_000_000))
                SavedShift(
                    Shift(
                        workplaceId = place(),
                        workplaceName = text(20).ifEmpty { null },
                        zone = zones.random(this),
                        start = ShiftTime(start, TimeSource.entries.random(this), needsReview = nextBoolean()),
                        end = if (nextInt(5) == 0) null
                        else ShiftTime.manual(start.plusMillis(nextLong(0, 90_000_000))),
                        activeSlot = null,
                        notes = text(60),
                        hourlyRate = if (nextBoolean()) nextLong(1, 50_000) else null,
                        breakMinutes = nextInt(0, 120),
                        extraPercent = nextLong(1, 1_000_000).takeIf { _ -> it % 3 == 0 },
                        extraAmount = nextLong(1, 1_000_000).takeIf { _ -> it % 3 == 1 },
                    ),
                    emptyList(),
                )
            },
        )
    }

    @Test
    fun `whatever the app writes, it can read again without a difference`() {
        repeat(300) { seed ->
            val contents = Random(seed).contents()
            assertWithMessage("seed $seed").that(PlanFile.read(PlanFile.write(contents, now)))
                .isEqualTo(contents)
        }
    }

    @Test
    fun `a damaged or manipulated file is refused or harmless, but never crashes`() {
        val nasty = listOf(
            "+999999999-12-31", "-999999999-01-01", "9999-12-31", "24:00", "", "null", "-1", "1e999",
            "9223372036854775807", "NaN", "\u0000", "../../databases/x", "XXX", "GMT+18:00", "true", "[]",
        )
        var accepted = 0
        repeat(3_000) { seed ->
            val random = Random(seed)
            val text = PlanFile.write(random.contents(), now)
            val broken = when (random.nextInt(4)) {
                0 -> text.removeRange(random.nextInt(text.length).let { it..minOf(it + random.nextInt(40), text.length - 1) })
                1 -> StringBuilder(text).apply { setCharAt(random.nextInt(length), "\"{}[],:0-".random(random)) }.toString()
                else -> {
                    val values = Regex("""(?<=: )("[^"\n]*"|-?[0-9.]+|null)""").findAll(text).toList()
                    val value = nasty.random(random).let { if (random.nextBoolean()) "\"$it\"" else it }
                    text.replaceRange(values.random(random).range, value)
                }
            }
            val contents = try {
                PlanFile.read(broken)
            } catch (_: PlanFileException) {
                return@repeat
            }
            accepted++
            // Everything the app does with the contents afterwards has to work as well.
            for (zone in zones) {
                contents.planned.forEach {
                    ScheduleCalendar.occurrence(it, zone).end.toEpochMilli()
                    Plans.reminderAt(it, zone)?.toEpochMilli()
                    ScheduleCalendar.clashOf(it, contents.schedules, contents.planned, zone)
                }
                contents.schedules.forEach {
                    ScheduleCalendar.clashOf(it, contents.schedules, contents.planned, LocalDate.of(2026, 12, 28), zone)
                }
                ScheduleCalendar.currentOrNext(contents.schedules, now, zone, contents.planned)
            }
            PayRates(contents.pay, contents.workplaces).total(contents.shifts.orEmpty().map { it.shift }, now)
        }
        assertThat(accepted).isGreaterThan(100)
    }

    @Test
    fun `days the app could not calculate with are refused`() {
        val base = PlanContents(
            PaySettings(null, Currency.getInstance("EUR")),
            listOf(Workplace(1, "A", 1.0, 1.0)),
            listOf(
                Schedule(
                    workplaceId = 1, days = setOf(DayOfWeek.MONDAY), startTime = LocalTime.NOON,
                    endTime = LocalTime.MIDNIGHT, firstDate = LocalDate.of(2027, 1, 1),
                    lastDate = LocalDate.of(2027, 1, 2), skippedDates = setOf(LocalDate.of(2027, 1, 3)),
                ),
            ),
            listOf(PlannedShift(workplaceId = 1, date = LocalDate.of(2027, 1, 4), startTime = LocalTime.NOON, endTime = LocalTime.MIDNIGHT)),
        )
        val text = PlanFile.write(base, now)
        for (day in 1..4) for (bad in listOf("+999999999-12-31", "-0044-03-15", "2200-01-02")) {
            val old = "2027-01-0$day"
            assertThat(text).contains(old)
            assertThrows("$old $bad", PlanFileException::class.java) { PlanFile.read(text.replace(old, bad)) }
        }
    }

    @Test
    fun `texts longer than the limit are cut instead of making the backup unreadable`() {
        val long = "x".repeat(50_000)
        val shift = Shift(
            workplaceId = 1, workplaceName = long, zone = zones[0], start = ShiftTime.manual(now),
            end = ShiftTime.manual(now), activeSlot = null, notes = long,
        )
        val read = PlanFile.read(
            PlanFile.write(
                PlanContents(
                    PaySettings(null, Currency.getInstance("EUR")),
                    listOf(Workplace(1, long, 1.0, 1.0)),
                    emptyList(),
                    listOf(PlannedShift(workplaceId = 1, date = LocalDate.of(2027, 1, 4), startTime = LocalTime.NOON, endTime = LocalTime.MIDNIGHT, notes = long)),
                    listOf(SavedShift(shift, emptyList())),
                ),
                now,
            ),
        )
        assertThat(read.shifts!!.single().shift.notes).hasLength(PlanFile.LONGEST_NOTE)
        assertThat(read.planned.single().notes).hasLength(PlanFile.LONGEST_NOTE)
        assertThat(read.workplaces.single().name).hasLength(PlanFile.LONGEST_NAME)
    }
}
