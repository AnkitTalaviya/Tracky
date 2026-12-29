package com.shifttracker.app.domain

import com.google.common.truth.Truth.assertThat
import com.shifttracker.app.export.Period
import org.junit.Test
import java.time.LocalDate

class PayPeriodTest {
    private fun day(text: String) = LocalDate.parse(text)

    private fun period(from: String, to: String) = Period(day(from), day(to))

    @Test
    fun `a month from the 16th`() {
        val pay = PayPeriod(PayPeriodKind.MONTH, day("2026-05-16"))
        assertThat(pay.at(day("2026-12-15"))).isEqualTo(period("2026-11-16", "2026-12-15"))
        assertThat(pay.at(day("2026-12-16"))).isEqualTo(period("2026-12-16", "2027-01-15"))
        assertThat(pay.at(day("2026-12-16"), -1)).isEqualTo(period("2026-11-16", "2026-12-15"))
    }

    @Test
    fun `two weeks count from any start, before and after it`() {
        val pay = PayPeriod(PayPeriodKind.TWO_WEEKS, day("2026-12-07"))
        assertThat(pay.at(day("2026-12-20"))).isEqualTo(period("2026-12-07", "2026-12-20"))
        assertThat(pay.at(day("2026-12-21"))).isEqualTo(period("2026-12-21", "2027-01-03"))
        assertThat(pay.at(day("2026-12-06"))).isEqualTo(period("2026-11-23", "2026-12-06"))
    }

    @Test
    fun `periods follow each other without a gap, whatever the first day`() {
        for (kind in PayPeriodKind.entries) for (first in listOf("2026-01-01", "2026-01-29", "2026-01-31", "2024-02-29")) {
            val pay = PayPeriod(kind, day(first))
            for (offset in 0L..800L step 13) {
                val today = day("2023-06-01").plusDays(offset)
                val now = pay.at(today)
                assertThat(today in now).isTrue()
                assertThat(pay.at(today, 1).from).isEqualTo(now.to!!.plusDays(1))
                assertThat(pay.at(today, -1).to).isEqualTo(now.from!!.minusDays(1))
            }
        }
    }

    @Test
    fun `it survives being stored and damaged text is refused`() {
        for (kind in PayPeriodKind.entries) {
            val pay = PayPeriod(kind, day("2026-12-07"))
            assertThat(PayPeriod.parse(pay.toText())).isEqualTo(pay)
        }
        for (text in listOf("", "month", "month 2026-02-30", "year 2026-01-01", "week +999999999-01-01", "week 2026-01-01 x")) {
            assertThat(PayPeriod.parse(text)).isNull()
        }
    }

    @Test
    fun `a vacation counts days with shifts, or else Monday to Friday`() {
        val friday = day("2026-12-11")
        val tuesday = day("2026-12-15")
        assertThat(DaysOff.counted(friday, tuesday, emptySet()))
            .containsExactly(friday, day("2026-12-14"), tuesday).inOrder()
        assertThat(DaysOff.counted(friday, tuesday, setOf(day("2026-12-12")))).containsExactly(day("2026-12-12"))
        assertThat(DaysOff.counted(friday.plusDays(1), friday.plusDays(1), emptySet())).hasSize(1)
        assertThat(DaysOff.counted(friday.plusDays(1), friday.plusDays(2), emptySet())).hasSize(2)
        assertThat(DaysOff.counted(friday, friday.plusYears(50), emptySet()).size).isAtMost(366)
    }

    @Test
    fun `a search needs every word, in any order and case`() {
        assertThat(ShiftHistory.matches("cafe KIM", "Kim at Corner Cafe")).isTrue()
        assertThat(ShiftHistory.matches("cafe tim", "Kim at Corner Cafe")).isFalse()
        assertThat(ShiftHistory.matches("  ", "anything")).isTrue()
    }
}
