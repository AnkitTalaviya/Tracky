package com.shifttracker.app.domain

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.shifttracker.app.model.PlannedShift
import com.shifttracker.app.model.Schedule
import com.shifttracker.app.model.Shift
import com.shifttracker.app.model.ShiftTime
import org.junit.Test
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Currency
import kotlin.random.Random

/** Compares the calculations with slow but obvious ones, on thousands of random schedules. */
class ScheduleOracleTest {
    private val berlin = ZoneId.of("Europe/Berlin")
    private val utc = ZoneId.of("UTC")

    /** The week in which the clocks go forward. */
    private val monday = LocalDate.of(2027, 3, 22)

    private fun Random.time() = LocalTime.of(nextInt(24), listOf(0, 15, 30, 45).random(this))

    private fun Random.schedule(id: Long) = Schedule(
        id = id,
        workplaceId = nextLong(1, 4),
        days = DayOfWeek.entries.shuffled(this).take(nextInt(1, 3)).toSet(),
        startTime = time(),
        endTime = time(),
        firstDate = if (nextBoolean()) monday.plusDays(nextLong(-20, 60)) else null,
        lastDate = if (nextInt(3) == 0) monday.plusDays(nextLong(0, 100)) else null,
        skippedDates = List(nextInt(3)) { monday.plusDays(nextLong(30)) }.toSet(),
    )

    private fun Random.plan(id: Long) = PlannedShift(
        id = id, workplaceId = null, date = monday.plusDays(nextLong(14)), startTime = time(), endTime = time(),
    )

    private fun Random.schedules() = List(nextInt(4)) { schedule(it + 1L) }
    private fun Random.plans() = List(nextInt(4)) { plan(it + 1L) }

    private fun all(schedules: List<Schedule>, plans: List<PlannedShift>, from: LocalDate, days: Long, zone: ZoneId) =
        (0..days).flatMap { offset ->
            val date = from.plusDays(offset)
            schedules.filter { it.startsOn(date) }.map { ScheduleCalendar.occurrence(it, date, zone) }
        } + plans.map { ScheduleCalendar.occurrence(it, zone) }

    private fun Occurrence.hits(other: Occurrence) = maxOf(start, other.start) < minOf(end, other.end)

    @Test
    fun `every collision of a single shift is found and none is made up`() {
        var collisions = 0
        repeat(4_000) { seed ->
            val random = Random(seed)
            val schedules = random.schedules()
            val plans = random.plans()
            // Half of the time an existing plan that is being changed, which must not hit itself.
            val plan = random.plan(if (random.nextBoolean()) 0 else 1)
            val wanted = ScheduleCalendar.occurrence(plan, berlin)
            val expected = all(schedules, plans.filter { plan.id == 0L || it.id != plan.id }, monday.minusDays(3), 25, berlin)
                .any { it.hits(wanted) }
            val found = ScheduleCalendar.clashOf(plan, schedules, plans, berlin)
            assertWithMessage("seed $seed").that(found != null).isEqualTo(expected)
            if (found != null) {
                collisions++
                assertThat(found.hits(wanted)).isTrue()
            }
        }
        assertThat(collisions).isIn(200..3_800)
    }

    @Test
    fun `every collision of a weekly shift is found, also months ahead`() {
        var collisions = 0
        repeat(1_500) { seed ->
            val random = Random(seed)
            val schedules = random.schedules()
            val plans = random.plans()
            val series = random.schedule(if (random.nextBoolean()) 0 else 1)
            val wanted = all(listOf(series), emptyList(), monday, 300, utc)
            val others = all(schedules.filter { it.id != series.id }, plans, monday.minusDays(1), 301, utc)
            val expected = others.any { other -> wanted.any { it.hits(other) } }
            val found = ScheduleCalendar.clashOf(series, schedules, plans, monday, utc)
            assertWithMessage("seed $seed").that(found != null).isEqualTo(expected)
            if (found != null) {
                collisions++
                assertThat(wanted.any { it.hits(found) }).isTrue()
            }
        }
        assertThat(collisions).isIn(100..1_400)
    }

    @Test
    fun `the next shift is the right one however far away it is`() {
        repeat(2_000) { seed ->
            val random = Random(seed)
            val schedules = random.schedules()
            val plans = random.plans()
            val now = monday.atStartOfDay(berlin).toInstant().plus(random.nextLong(20_000), ChronoUnit.MINUTES)
            val expected = all(schedules, plans, monday.minusDays(2), 400, berlin)
                .filter { it.end > now }.minOfOrNull { it.start }
            assertWithMessage("seed $seed")
                .that(ScheduleCalendar.currentOrNext(schedules, now, berlin, plans)?.start).isEqualTo(expected)
        }
    }

    @Test
    fun `a schedule for next month and one after a long holiday are the next shift`() {
        val now = Instant.parse("2026-12-29T12:00:00Z")
        val base = Schedule(1, 1, setOf(DayOfWeek.MONDAY), LocalTime.of(9, 0), LocalTime.of(17, 0))
        fun next(schedule: Schedule) = ScheduleCalendar.currentOrNext(listOf(schedule), now, berlin)?.date

        assertThat(next(base.copy(firstDate = LocalDate.of(2027, 2, 1)))).isEqualTo(LocalDate.of(2027, 2, 1))
        val holiday = (0L..3).map { LocalDate.of(2027, 1, 4).plusWeeks(it) }.toSet()
        assertThat(next(base.copy(skippedDates = holiday))).isEqualTo(LocalDate.of(2027, 2, 1))
        assertThat(next(base.copy(lastDate = LocalDate.of(2026, 12, 28)))).isNull()
        assertThat(next(base.copy(days = emptySet()))).isNull()
    }

    @Test
    fun `overlaps in the history match a comparison of every pair`() {
        val noon = Instant.parse("2026-12-07T12:00:00Z")
        val now = noon.plus(Duration.ofDays(3))
        repeat(2_000) { seed ->
            val random = Random(seed)
            val shifts = List(random.nextInt(2, 9)) { index ->
                val start = noon.plus(random.nextLong(2_000), ChronoUnit.MINUTES).plusSeconds(random.nextLong(60))
                Shift(
                    id = index + 1L, workplaceId = null, workplaceName = null, zone = berlin,
                    start = ShiftTime.manual(start),
                    end = if (random.nextInt(8) == 0) null
                    else ShiftTime.manual(start.plus(random.nextLong(5, 600), ChronoUnit.MINUTES)),
                    activeSlot = null,
                )
            }
            fun Instant.minute() = truncatedTo(ChronoUnit.MINUTES)
            val expected = shifts.filter { a ->
                a.end != null && shifts.any { b ->
                    a !== b && b.end != null && a.start.at.minute() < b.end.at.minute() &&
                        b.start.at.minute() < a.end.at.minute()
                }
            }.map { it.id }.toSet()
            val found = ShiftHistory.reviewReasons(shifts, now)
                .filterValues { ReviewReason.OVERLAPS in it }.keys
            assertWithMessage("seed $seed").that(found).isEqualTo(expected)
        }
    }

    @Test
    fun `totals always equal the sum of their rows`() {
        val now = Instant.parse("2026-12-28T10:00:00Z")
        repeat(500) { seed ->
            val random = Random(seed)
            val currency = Currency.getInstance(listOf("EUR", "JPY", "KWD").random(random))
            val rates = PayRates(currency, random.nextLong(1, 90_000).takeIf { random.nextBoolean() }, mapOf(1L to random.nextLong(1, 90_000)))
            val shifts = List(random.nextInt(1, 30)) {
                val start = now.minusSeconds(random.nextLong(100, 5_000_000))
                Shift(
                    id = it + 1L, workplaceId = random.nextLong(1, 3), workplaceName = "W", zone = berlin,
                    start = ShiftTime.manual(start),
                    end = ShiftTime.manual(start.plusSeconds(random.nextLong(0, 50_000))).takeIf { random.nextInt(9) > 0 },
                    activeSlot = null, breakMinutes = random.nextInt(60),
                    extraPercent = random.nextLong(1, 200_000).takeIf { random.nextInt(3) == 0 },
                )
            }
            val pays = shifts.mapNotNull { rates.payOf(it, now) }
            assertThat(rates.total(shifts, now)).isEqualTo(pays.sum().takeIf { pays.isNotEmpty() })
            // Nothing smaller than the smallest coin.
            val coin = listOf(1_000L, 100, 10, 1)[Money.digits(currency)]
            assertThat(pays.all { it >= 0 && it % coin == 0L }).isTrue()
            val weeks = ShiftHistory.byWeek(shifts, DayOfWeek.MONDAY, now)
            assertThat(weeks.flatMap { it.days }.flatMap { it.shifts }).containsExactlyElementsIn(shifts)
            assertThat(weeks.fold(Duration.ZERO) { sum, week -> sum + week.total }).isEqualTo(ShiftHistory.total(shifts, now))
        }
    }

    @Test
    fun `updating the shared calendar always ends with exactly my shifts and then stops`() {
        repeat(1_000) { seed ->
            val random = Random(seed)
            val start = Instant.parse("2027-01-01T08:00:00Z")
            fun events() = List(random.nextInt(8)) {
                val from = start.plusSeconds(3_600 * random.nextLong(5))
                SharedEvent("Me", from, from.plusSeconds(3_600))
            }
            val calendar = events().withIndex().associate { it.index.toLong() to it.value }.toMutableMap()
            val wanted = events().distinct()
            val changes = SharedPlan.changes(calendar, wanted)
            changes.remove.forEach(calendar::remove)
            changes.add.forEachIndexed { index, event -> calendar[100L + index] = event }
            assertThat(calendar.values).containsExactlyElementsIn(wanted)
            val again = SharedPlan.changes(calendar, wanted)
            assertThat(again.add).isEmpty()
            assertThat(again.remove).isEmpty()
        }
    }
}
