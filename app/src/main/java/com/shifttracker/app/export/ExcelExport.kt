package com.shifttracker.app.export

import com.shifttracker.app.R
import com.shifttracker.app.domain.Money
import com.shifttracker.app.format.Formats
import com.shifttracker.app.model.ShiftTime
import java.io.OutputStream
import java.time.Duration
import java.time.LocalDateTime
import java.time.ZoneId

/** The history as a workbook with one sheet each for shifts, weeks and the weekly schedule. */
class ExcelExport(private val labels: ReportLabels, private val formats: Formats) {

    fun write(report: Report, out: OutputStream) = Xlsx.write(
        listOfNotNull(shifts(report), daysOff(report), weeks(report), schedule(report)),
        Money.digits(report.rates.currency),
        out,
    )

    private fun shifts(report: Report): Sheet {
        val code = report.rates.currency.currencyCode
        val header = headings(
            labels[R.string.report_date],
            labels[R.string.workplace],
            labels[R.string.start],
            labels[R.string.end],
            labels[R.string.unpaid_break],
            labels[R.string.report_hours],
            labels.withUnit(R.string.hourly_rate, code),
            labels.withUnit(R.string.extra_pay, code),
            labels.withUnit(R.string.pay, code),
            labels[R.string.report_start_source],
            labels[R.string.report_end_source],
            labels[R.string.report_to_check],
            labels[R.string.notes],
        )
        val rows = report.shifts.map { exported ->
            val shift = exported.shift
            listOf(
                Cell.Date(shift.start.at.atZone(shift.zone).toLocalDate()),
                Cell.Text(shift.workplaceName.orEmpty()),
                Cell.Time(local(shift.start, shift.zone)),
                shift.end?.let { Cell.Time(local(it, shift.zone)) }
                    ?: Cell.Text(labels.missingEnd(shift)),
                if (shift.breakMinutes == 0) Cell.Empty
                else Cell.Hours(Duration.ofMinutes(shift.breakMinutes.toLong())),
                exported.worked?.let { Cell.Hours(it) } ?: Cell.Empty,
                exported.rate?.let { Cell.Amount(Money.toDecimal(it)) } ?: Cell.Empty,
                exported.extra?.let { Cell.Amount(Money.toDecimal(it)) } ?: Cell.Empty,
                exported.pay?.let { Cell.Amount(Money.toDecimal(it)) } ?: Cell.Empty,
                Cell.Text(labels.source(shift.start)),
                Cell.Text(shift.end?.let(labels::source).orEmpty()),
                Cell.Text(exported.reasons.joinToString("; ", transform = labels::reason)),
                Cell.Text(shift.notes, wraps = true),
            )
        }
        val last = rows.size + 1
        val total = listOf(
            Cell.Text(labels[R.string.total], bold = true),
            Cell.Empty,
            Cell.Empty,
            Cell.Empty,
            Cell.Empty,
            Cell.Hours(report.worked, bold = true, sumOf = "F2:F$last"),
            Cell.Empty,
            Cell.Empty,
            report.shiftPay?.let { Cell.Amount(Money.toDecimal(it), bold = true, sumOf = "I2:I$last") }
                ?: Cell.Empty,
        )
        return Sheet(
            labels[R.string.report_shifts],
            listOf(12, 22, 11, 11, 13, 9, 18, 16, 16, 24, 24, 28, 40),
            listOf(header) + rows + if (rows.isEmpty()) emptyList() else listOf(total),
        ).withoutPay(report, 6..8)
    }

    /** Null if there are none, because most people never look for this sheet. */
    private fun daysOff(report: Report): Sheet? {
        if (report.daysOff.isEmpty()) return null
        val code = report.rates.currency.currencyCode
        val header = headings(
            labels[R.string.report_date],
            labels[R.string.days_off],
            labels[R.string.workplace],
            labels[R.string.off_paid_hours],
            labels.withUnit(R.string.hourly_rate, code),
            labels.withUnit(R.string.pay, code),
        )
        val rows = report.daysOff.sortedBy { it.date }.map { day ->
            listOf(
                Cell.Date(day.date),
                Cell.Text(labels[dayOffLabel(day.kind)]),
                Cell.Text(day.workplaceName.orEmpty()),
                Cell.Hours(day.paid),
                report.rates.rateOf(day)?.let { Cell.Amount(Money.toDecimal(it)) } ?: Cell.Empty,
                report.rates.payOf(day)?.let { Cell.Amount(Money.toDecimal(it)) } ?: Cell.Empty,
            )
        }
        return Sheet(labels[R.string.days_off], listOf(12, 18, 22, 16, 18, 16), listOf(header) + rows)
            .withoutPay(report, 4..5)
    }

    private fun weeks(report: Report): Sheet {
        val header = headings(
            labels[R.string.report_week_from],
            labels[R.string.report_week_to],
            labels[R.string.report_shifts],
            labels[R.string.report_hours],
            labels.withUnit(R.string.pay, report.rates.currency.currencyCode),
            labels.withUnit(R.string.days_off, report.rates.currency.currencyCode),
        )
        val rows = report.weeks.map { week ->
            listOf(
                Cell.Date(week.firstDay),
                Cell.Date(week.firstDay.plusDays(6)),
                Cell.Count(week.shifts.size),
                Cell.Hours(week.worked),
                week.shiftPay?.let { Cell.Amount(Money.toDecimal(it)) } ?: Cell.Empty,
                week.daysOffPay?.let { Cell.Amount(Money.toDecimal(it)) } ?: Cell.Empty,
            )
        }
        return Sheet(labels[R.string.report_weeks], listOf(12, 12, 9, 9, 16, 16), listOf(header) + rows)
            .withoutPay(report, 4..5)
    }

    private fun schedule(report: Report): Sheet {
        val header = headings(
            labels[R.string.workplace],
            labels[R.string.workdays],
            labels[R.string.start],
            labels[R.string.end],
            labels[R.string.report_hours],
            labels.withUnit(R.string.hourly_rate, report.rates.currency.currencyCode),
        )
        val names = report.workplaces.associate { it.id to it.name }
        val rows = report.schedules.map { schedule ->
            listOf(
                Cell.Text(names[schedule.workplaceId].orEmpty()),
                Cell.Text(formats.weekdays(schedule.days)),
                Cell.Text(schedule.startTime.toString()),
                Cell.Text(schedule.endTime.toString()),
                Cell.Hours(schedule.nominalDuration),
                report.rates.usualRate(schedule.workplaceId)
                    ?.let { Cell.Amount(Money.toDecimal(it)) } ?: Cell.Empty,
            )
        }
        return Sheet(
            labels[R.string.tab_schedule],
            listOf(22, 24, 9, 9, 9, 18),
            listOf(header) + rows,
        ).withoutPay(report, 5..5)
    }

    /** Leaves out the columns about pay unless they are wanted. All sums stand to their left. */
    private fun Sheet.withoutPay(report: Report, payColumns: IntRange): Sheet {
        if (report.includesPay) return this
        fun <T> List<T>.others() = filterIndexed { index, _ -> index !in payColumns }
        return Sheet(name, widths.others(), rows.map { it.others() })
    }

    private fun headings(vararg names: String) = names.map { Cell.Text(it, bold = true) }

    private fun local(time: ShiftTime, zone: ZoneId): LocalDateTime =
        time.at.atZone(zone).toLocalDateTime().withSecond(0).withNano(0)
}
