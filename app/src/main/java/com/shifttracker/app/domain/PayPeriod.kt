package com.shifttracker.app.domain

import com.shifttracker.app.export.Period
import java.time.DateTimeException
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

enum class PayPeriodKind { CALENDAR_MONTH, MONTH, WEEK, TWO_WEEKS, FOUR_WEEKS }

/** The time that one payslip covers. */
data class PayPeriod(
    val kind: PayPeriodKind = PayPeriodKind.CALENDAR_MONTH,
    /** The first day of any one period. All others follow from it. */
    val start: LocalDate = LocalDate.of(2024, 1, 1),
) {
    val isCustom: Boolean get() = kind != PayPeriodKind.CALENDAR_MONTH

    /** The period that contains [day], or one as many [steps] later. */
    fun at(day: LocalDate, steps: Long = 0): Period = when (kind) {
        PayPeriodKind.CALENDAR_MONTH -> Period.month(day.withDayOfMonth(1).plusMonths(steps))
        PayPeriodKind.MONTH -> {
            val month = YearMonth.from(day)
            val current = if (day >= startIn(month)) month else month.minusMonths(1)
            val chosen = current.plusMonths(steps)
            Period(startIn(chosen), startIn(chosen.plusMonths(1)).minusDays(1))
        }

        PayPeriodKind.WEEK -> weeks(day, 1, steps)
        PayPeriodKind.TWO_WEEKS -> weeks(day, 2, steps)
        PayPeriodKind.FOUR_WEEKS -> weeks(day, 4, steps)
    }

    /** From the 31st on means from the last day of shorter months. */
    private fun startIn(month: YearMonth): LocalDate =
        month.atDay(minOf(start.dayOfMonth, month.lengthOfMonth()))

    private fun weeks(day: LocalDate, weeks: Long, steps: Long): Period {
        val length = weeks * 7
        val index = Math.floorDiv(ChronoUnit.DAYS.between(start, day), length) + steps
        val first = start.plusDays(index * length)
        return Period(first, first.plusDays(length - 1))
    }

    fun toText(): String = "${kind.name.lowercase(java.util.Locale.ROOT)} $start"

    companion object {
        /** Null if [text] does not come from [toText]. */
        fun parse(text: String): PayPeriod? {
            val (name, date) = text.split(" ").takeIf { it.size == 2 } ?: return null
            val kind = PayPeriodKind.entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: return null
            return try {
                PayPeriod(kind, LocalDate.parse(date)).takeIf { it.start.year in 1970..2200 }
            } catch (_: DateTimeException) {
                null
            }
        }
    }
}
