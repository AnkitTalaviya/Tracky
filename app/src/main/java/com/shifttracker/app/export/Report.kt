package com.shifttracker.app.export

import com.shifttracker.app.domain.PayRates
import com.shifttracker.app.domain.ShiftHistory
import com.shifttracker.app.model.Schedule
import com.shifttracker.app.model.Shift
import com.shifttracker.app.model.Workplace
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/** The days a report covers. Open ends reach back to the first and forward to the last shift. */
data class Period(val from: LocalDate? = null, val to: LocalDate? = null) {

    operator fun contains(date: LocalDate): Boolean =
        (from == null || date >= from) && (to == null || date <= to)

    companion object {
        val ALL = Period()

        fun week(day: LocalDate, firstDayOfWeek: DayOfWeek): Period {
            val first = day.with(TemporalAdjusters.previousOrSame(firstDayOfWeek))
            return Period(first, first.plusDays(6))
        }

        fun month(day: LocalDate) =
            Period(day.withDayOfMonth(1), day.with(TemporalAdjusters.lastDayOfMonth()))
    }
}

/** A week of the report. Only shifts inside the report's period are in it. */
class ReportWeek(
    val firstDay: LocalDate,
    val shifts: List<ExportedShift>,
    val worked: Duration,
    val pay: Long?,
)

/** What the PDF and the Excel file show: oldest shift first, grouped by week. */
class Report(
    val period: Period,
    val shifts: List<ExportedShift>,
    val rates: PayRates,
    val workplaces: List<Workplace>,
    val schedules: List<Schedule>,
    firstDayOfWeek: DayOfWeek,
    val now: Instant,
    /** Whether the user wants rates and pay in the file. */
    val includesPay: Boolean = false,
    /** Set if the report covers a single place. */
    val placeName: String? = null,
) {
    val worked: Duration = worked(shifts)
    val pay: Long? = pay(shifts)

    /** Without any rate, the pay columns would only be empty. */
    val showsPay: Boolean = includesPay && shifts.any { it.rate != null || it.pay != null }

    val weeks: List<ReportWeek> = shifts
        .groupBy {
            ShiftHistory.dayOf(it.shift).with(TemporalAdjusters.previousOrSame(firstDayOfWeek))
        }
        .toSortedMap()
        .map { (firstDay, shifts) -> ReportWeek(firstDay, shifts, worked(shifts), pay(shifts)) }

    // A running shift is not over, so an exported file does not count it yet.
    private fun worked(shifts: List<ExportedShift>): Duration =
        shifts.fold(Duration.ZERO) { sum, it -> sum + (it.worked ?: Duration.ZERO) }

    private fun pay(shifts: List<ExportedShift>): Long? =
        shifts.mapNotNull { it.pay }.takeIf { it.isNotEmpty() }?.sum()
}

/** Null while the shift is running or if its end is unknown. */
fun Shift.finishedDuration(): Duration? = end?.let { duration(it.at) }
