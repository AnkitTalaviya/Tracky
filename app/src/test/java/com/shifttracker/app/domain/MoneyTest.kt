package com.shifttracker.app.domain

import com.google.common.truth.Truth.assertThat
import com.shifttracker.app.model.Shift
import com.shifttracker.app.model.ShiftTime
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.util.Currency
import java.util.Locale

class MoneyTest {
    private val euro = Currency.getInstance("EUR")
    private val yen = Currency.getInstance("JPY")
    private val start = Instant.parse("2026-12-07T08:00:00Z")

    private fun shift(minutes: Long?, workplaceId: Long? = 1, rate: Long? = null) = Shift(
        workplaceId = workplaceId,
        workplaceName = null,
        zone = ZoneId.of("UTC"),
        start = ShiftTime.manual(start),
        end = minutes?.let { ShiftTime.manual(start.plusSeconds(it * 60)) },
        activeSlot = null,
        hourlyRate = rate,
    )

    @Test
    fun `pay is rounded half up to the smallest coin of the currency`() {
        // 15.50 for 8 h 5 min is 125.291666…
        assertThat(Money.pay(15_500, Duration.ofMinutes(485), euro)).isEqualTo(125_290)
        assertThat(Money.pay(10_010, Duration.ofMinutes(30), euro)).isEqualTo(5_010)
        assertThat(Money.pay(1_100_000, Duration.ofMinutes(100), yen)).isEqualTo(1_833_000)
    }

    @Test
    fun `rates are read with point or comma`() {
        fun read(text: String, locale: Locale = Locale.US) = Money.parseRate(text, locale)
        assertThat(read("15")).isEqualTo(15_000)
        assertThat(read(" 15.5 ")).isEqualTo(15_500)
        assertThat(read("15,50")).isEqualTo(15_500)
        assertThat(read("15.125")).isEqualTo(15_125)
        assertThat(read("15,125", Locale.GERMANY)).isEqualTo(15_125)
    }

    @Test
    fun `ambiguous and impossible rates are refused`() {
        for (text in listOf("", "0", "-5", "1,500", "1,234.50", "15.", "1e5", "abc", "99999999")) {
            assertThat(Money.parseRate(text, Locale.US)).isNull()
        }
        assertThat(Money.parseRate("1.500", Locale.GERMANY)).isNull()
    }

    @Test
    fun `a rate survives being shown and read again`() {
        for (locale in listOf(Locale.US, Locale.GERMANY)) {
            for (rate in listOf(15_000L, 15_500L, 15_125L, 100_000L)) {
                assertThat(Money.parseRate(Money.editable(rate, locale), locale)).isEqualTo(rate)
            }
        }
    }

    @Test
    fun `the most specific rate wins`() {
        val rates = PayRates(euro, standard = 10_000, byWorkplace = mapOf(1L to 20_000L))
        assertThat(rates.payOf(shift(60, rate = 30_000), start)).isEqualTo(30_000)
        assertThat(rates.payOf(shift(60), start)).isEqualTo(20_000)
        assertThat(rates.payOf(shift(60, workplaceId = 2), start)).isEqualTo(10_000)
        assertThat(rates.payOf(shift(60, workplaceId = null), start)).isEqualTo(10_000)
    }

    @Test
    fun `extra pay comes on top as a percentage or an amount`() {
        val rates = PayRates(euro, standard = 15_500, byWorkplace = emptyMap())
        val plain = shift(7 * 60)
        // 25 percent of 108.50 is 27.125.
        val percent = plain.copy(extraPercent = 25_000)
        val amount = plain.copy(extraAmount = 20_000)
        assertThat(rates.extraOf(plain, start)).isNull()
        assertThat(rates.extraOf(percent, start)).isEqualTo(27_130)
        assertThat(rates.payOf(percent, start)).isEqualTo(135_630)
        assertThat(rates.payOf(amount, start)).isEqualTo(128_500)
        assertThat(rates.totalExtra(listOf(plain, percent, amount), start)).isEqualTo(47_130)
        assertThat(rates.payOf(amount.copy(end = null), start)).isNull()

        val none = PayRates(euro, null, emptyMap())
        assertThat(none.payOf(amount, start)).isEqualTo(20_000)
        assertThat(none.payOf(percent, start)).isNull()
    }

    @Test
    fun `pay per hour is spread over the time worked`() {
        // 108.50 plus 20 in 7 hours is 18.357 an hour.
        assertThat(Money.perHour(128_500, Duration.ofHours(7), euro)).isEqualTo(18_360)
        assertThat(Money.perHour(10_000, Duration.ofMinutes(30), euro)).isEqualTo(20_000)
        assertThat(Money.perHour(10_000, Duration.ZERO, euro)).isNull()
    }

    @Test
    fun `an unpaid break is not paid`() {
        val rates = PayRates(euro, standard = 10_000, byWorkplace = emptyMap())
        assertThat(rates.payOf(shift(8 * 60).copy(breakMinutes = 30), start)).isEqualTo(75_000)
        assertThat(rates.payOf(shift(20).copy(breakMinutes = 30), start)).isEqualTo(0)
    }

    @Test
    fun `percentages have a limit`() {
        assertThat(Money.parsePercent("12.5", Locale.US)).isEqualTo(12_500)
        assertThat(Money.parsePercent("1000", Locale.US)).isEqualTo(1_000_000)
        assertThat(Money.parsePercent("1001", Locale.US)).isNull()
        assertThat(Money.parsePercent("-5", Locale.US)).isNull()
    }

    @Test
    fun `unknown is not zero, and totals match the rows`() {
        val none = PayRates(euro, null, emptyMap())
        assertThat(none.payOf(shift(60), start)).isNull()
        assertThat(none.total(listOf(shift(60)), start)).isNull()

        val rates = PayRates(euro, 10_010, emptyMap())
        assertThat(rates.payOf(shift(null), start)).isNull()
        // Each row rounds up to 5.01, so three of them are 15.03 and not 15.02.
        assertThat(rates.total(List(3) { shift(30) } + shift(null), start)).isEqualTo(15_030)
    }
}
