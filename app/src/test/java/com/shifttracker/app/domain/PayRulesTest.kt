package com.shifttracker.app.domain

import com.google.common.truth.Truth.assertThat
import com.shifttracker.app.domain.ExtraReason.NIGHT
import com.shifttracker.app.domain.ExtraReason.OVERTIME
import com.shifttracker.app.domain.ExtraReason.SUNDAY
import com.shifttracker.app.model.DayOff
import com.shifttracker.app.model.DayOffKind
import com.shifttracker.app.model.Shift
import com.shifttracker.app.model.ShiftTime
import org.junit.Test
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.Currency
import kotlin.random.Random

class PayRulesTest {
    private val berlin = ZoneId.of("Europe/Berlin")
    private val all = PayRules(nightPercent = 25_000, sundayPercent = 50_000, overtimePercent = 10_000)

    private fun at(text: String): Instant = LocalDateTime.parse(text).atZone(berlin).toInstant()

    private fun covered(rules: PayRules, from: String, to: String, breakMinutes: Long = 0): Map<ExtraReason, Long> {
        val worked = Duration.between(at(from), at(to)).minusMinutes(breakMinutes)
        return rules.coveredTime(at(from), at(to), worked, berlin).mapValues { it.value.toMinutes() }
    }

    @Test
    fun `a night runs over midnight`() {
        // 2026-12-07 is a Monday.
        assertThat(covered(all, "2026-12-07T20:00", "2026-12-08T04:00")).containsExactly(NIGHT, 360L)
        assertThat(covered(all, "2026-12-07T04:00", "2026-12-07T08:00")).containsExactly(NIGHT, 120L)
        assertThat(covered(all, "2026-12-07T06:00", "2026-12-07T14:00")).isEmpty()
    }

    @Test
    fun `a night within one day does not touch the next`() {
        val rules = PayRules(nightPercent = 1_000, nightFrom = LocalTime.of(0, 0), nightTo = LocalTime.of(5, 0))
        assertThat(covered(rules, "2026-12-07T22:00", "2026-12-08T06:00")).containsExactly(NIGHT, 300L)
    }

    @Test
    fun `sunday ends at midnight and adds to the night`() {
        assertThat(covered(all, "2026-12-05T22:00", "2026-12-06T04:00"))
            .containsExactly(NIGHT, 360L, SUNDAY, 240L)
        assertThat(covered(all, "2026-12-06T20:00", "2026-12-07T02:00"))
            .containsExactly(NIGHT, 240L, SUNDAY, 240L)
    }

    @Test
    fun `a break is not paid as overtime`() {
        assertThat(covered(all, "2026-12-07T08:00", "2026-12-07T18:30", 30)).containsExactly(OVERTIME, 120L)
        assertThat(covered(all, "2026-12-07T08:00", "2026-12-07T16:30", 30)).isEmpty()
    }

    @Test
    fun `no rule covers more than was worked`() {
        assertThat(covered(all, "2026-12-07T22:00", "2026-12-08T06:00", 60)).containsExactly(NIGHT, 420L)
    }

    @Test
    fun `nights are as long as they really were when the clocks change`() {
        assertThat(covered(all, "2026-03-28T22:00", "2026-03-29T06:00")[NIGHT]).isEqualTo(420)
        assertThat(covered(all, "2026-10-24T22:00", "2026-10-25T06:00")[NIGHT]).isEqualTo(540)
    }

    @Test
    fun `random shifts agree with counting every minute`() {
        val random = Random(3)
        repeat(400) {
            val rules = PayRules(
                nightPercent = 1_000,
                nightFrom = LocalTime.of(random.nextInt(24), random.nextInt(60)),
                nightTo = LocalTime.of(random.nextInt(24), random.nextInt(60)),
                sundayPercent = 1_000,
            )
            if (rules.nightFrom == rules.nightTo) return@repeat
            // Away from clock changes, where a time of day can be missing or happen twice.
            val start = at("2026-12-01T00:00").plusSeconds(random.nextLong(0, 40_000) * 60)
            val minutes = random.nextLong(1, 1_500)
            var night = 0L
            var sunday = 0L
            for (minute in 0 until minutes) {
                val local = start.plusSeconds(minute * 60).atZone(berlin)
                val time = local.toLocalTime()
                val isNight = if (rules.nightFrom < rules.nightTo) time >= rules.nightFrom && time < rules.nightTo
                else time >= rules.nightFrom || time < rules.nightTo
                if (isNight) night++
                if (local.dayOfWeek == DayOfWeek.SUNDAY) sunday++
            }
            val result = rules.coveredTime(start, start.plusSeconds(minutes * 60), Duration.ofMinutes(minutes), berlin)
            assertThat(result[NIGHT]?.toMinutes() ?: 0).isEqualTo(night)
            assertThat(result[SUNDAY]?.toMinutes() ?: 0).isEqualTo(sunday)
        }
    }

    @Test
    fun `rules survive being stored and damaged text is refused`() {
        for (rules in listOf(PayRules.OFF, all, PayRules(overtimePercent = 1, overtimeAfterMinutes = 0))) {
            assertThat(PayRules.parse(rules.toText())).isEqualTo(rules)
        }
        for (text in listOf("", "night", "night 5", "night 5 25:00 06:00", "sunday -1", "sunday 99999999", "overtime 5 -1", "x 5", "sunday 5;")) {
            assertThat(PayRules.parse(text)).isNull()
        }
    }

    @Test
    fun `automatic and entered extra pay add up`() {
        val rates = PayRates(Currency.getInstance("EUR"), 10_000, emptyMap(), rules = all)
        val shift = Shift(
            workplaceId = null, workplaceName = null, zone = berlin, activeSlot = null,
            start = ShiftTime.manual(at("2026-12-06T10:00")), end = ShiftTime.manual(at("2026-12-06T20:00")),
            extraAmount = 5_000,
        )
        // 100 for 10 h, 50 for Sunday, 2 for 2 h overtime, 5 by hand.
        assertThat(rates.payOf(shift, Instant.EPOCH)).isEqualTo(157_000)
        assertThat(rates.payOf(shift.copy(payRules = PayRules.OFF), Instant.EPOCH)).isEqualTo(105_000)
        assertThat(rates.copy(standard = null).payOf(shift, Instant.EPOCH)).isEqualTo(5_000)
    }

    @Test
    fun `a day off pays its hours and no extra`() {
        val rates = PayRates(Currency.getInstance("EUR"), 10_000, mapOf(1L to 20_000L), rules = all)
        val sunday = DayOff(date = LocalDate.of(2026, 12, 6), kind = DayOffKind.HOLIDAY, paidMinutes = 450, workplaceId = 1, workplaceName = null)
        assertThat(rates.payOf(sunday)).isEqualTo(150_000)
        assertThat(rates.payOf(sunday.copy(hourlyRate = 1_000))).isEqualTo(7_500)
        assertThat(rates.payOf(sunday.copy(paidMinutes = 0))).isEqualTo(0)
        assertThat(rates.copy(standard = null).payOf(sunday.copy(workplaceId = null))).isNull()
    }
}
