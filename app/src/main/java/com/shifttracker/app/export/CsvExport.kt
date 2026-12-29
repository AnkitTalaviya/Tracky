package com.shifttracker.app.export

import com.shifttracker.app.domain.Money
import com.shifttracker.app.domain.ReviewReason
import com.shifttracker.app.model.Shift
import com.shifttracker.app.model.ShiftTime
import com.shifttracker.app.model.TimeSource
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * Shift history as a table, one shift per row, in the RFC 4180 format spreadsheets read.
 *
 * Local dates and times are for reading. The ISO 8601 columns include the UTC offset, so they stay
 * unambiguous on the night the clocks go back. Headings are the same in every language, so scripts
 * that read the file do not depend on the phone's settings.
 */
object CsvExport {

    private const val LINE_END = "\r\n"

    /** Without it, Excel reads the file in an old encoding and garbles accents. */
    private const val BYTE_ORDER_MARK = "\uFEFF"

    private const val MINUTES_PER_HOUR = 60

    private val time = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
    private val dateAndTime = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.ROOT)

    private val columns = listOf(
        "Shift ID",
        "Workplace",
        "Status",
        "Start date",
        "Start time",
        "Start source",
        "End date",
        "End time",
        "End source",
        "Duration (h:mm)",
        "Duration (hours)",
        "To check",
        "Notes",
        "Time zone",
        "Start (ISO 8601)",
        "End (ISO 8601)",
        "Arrival detected at",
        "Arrival received at",
        "Departure detected at",
        "Departure received at",
        "Hourly rate",
        "Pay",
        "Currency",
        // New columns go last, so that programs reading the file by position keep working.
        "Unpaid break (minutes)",
        "Extra pay",
    )

    /** Left out if the file is to say nothing about pay. */
    private val payColumns = setOf("Hourly rate", "Pay", "Currency", "Extra pay")

    fun write(shifts: List<ExportedShift>, now: Instant, includesPay: Boolean): String {
        val kept = columns.indices.filter { includesPay || columns[it] !in payColumns }
        return buildString {
            append(BYTE_ORDER_MARK)
            appendRow(columns.slice(kept))
            shifts.forEach { appendRow(cells(it, now).slice(kept)) }
        }
    }

    private fun cells(exported: ExportedShift, now: Instant): List<String> {
        val shift = exported.shift
        val zone = shift.zone
        val minutes = if (shift.end == null) null else shift.duration(now)?.toMinutes()
        return listOf(
            shift.id.toString(),
            shift.workplaceName.orEmpty(),
            status(shift),
            shift.start.at.atZone(zone).toLocalDate().toString(),
            time.format(shift.start.at.atZone(zone)),
            source(shift.start),
            shift.end?.at?.atZone(zone)?.toLocalDate()?.toString().orEmpty(),
            shift.end?.at?.atZone(zone)?.let(time::format).orEmpty(),
            shift.end?.let(::source).orEmpty(),
            minutes?.let { "%d:%02d".format(Locale.ROOT, it / MINUTES_PER_HOUR, it % MINUTES_PER_HOUR) }
                .orEmpty(),
            minutes?.let { "%.2f".format(Locale.ROOT, it / MINUTES_PER_HOUR.toDouble()) }.orEmpty(),
            exported.reasons.joinToString("; ", transform = ::describe),
            shift.notes,
            zone.id,
            iso(shift.start.at, zone),
            shift.end?.at?.let { iso(it, zone) }.orEmpty(),
            local(shift.start.detectedAt, zone),
            local(shift.start.receivedAt, zone),
            local(shift.end?.detectedAt, zone),
            local(shift.end?.receivedAt, zone),
            exported.rate?.let { Money.toDecimal(it).toPlainString() }.orEmpty(),
            exported.pay?.let { Money.toDecimal(it).toPlainString() }.orEmpty(),
            exported.currency.orEmpty(),
            shift.breakMinutes.toString(),
            exported.extra?.let { Money.toDecimal(it).toPlainString() }.orEmpty(),
        )
    }

    private fun status(shift: Shift): String = when {
        shift.isActive -> "Running"
        shift.isEndMissing -> "End unknown"
        else -> "Ended"
    }

    private fun source(time: ShiftTime): String = when (time.source) {
        TimeSource.AUTOMATIC -> "Automatic (location-based estimate)"
        TimeSource.MANUAL -> "Manual"
    }

    private fun describe(reason: ReviewReason): String = when (reason) {
        ReviewReason.START_UNCERTAIN -> "Start time uncertain"
        ReviewReason.END_UNCERTAIN -> "End time uncertain"
        ReviewReason.END_MISSING -> "End time missing"
        ReviewReason.STILL_RUNNING -> "Running unusually long"
        ReviewReason.OVERLAPS -> "Overlaps another shift"
        ReviewReason.VERY_LONG -> "Longer than 24 hours"
    }

    private fun iso(instant: Instant, zone: ZoneId): String = DateTimeFormatter.ISO_OFFSET_DATE_TIME
        .format(instant.truncatedTo(ChronoUnit.SECONDS).atZone(zone))

    private fun local(instant: Instant?, zone: ZoneId): String =
        instant?.atZone(zone)?.let(dateAndTime::format).orEmpty()

    private fun StringBuilder.appendRow(cells: List<String>) {
        cells.joinTo(this, separator = ",", transform = ::escape)
        append(LINE_END)
    }

    private fun escape(cell: String): String {
        // Spreadsheets run cells that begin like this as formulas. A note such as "-30 min break"
        // would show up as an error, so the apostrophe marks it as text.
        val safe = if (cell.isNotEmpty() && cell.first() in "=+-@\t\r") "'$cell" else cell
        val needsQuotes = safe.any { it in "\",\r\n" } || safe != safe.trim()
        return if (needsQuotes) "\"" + safe.replace("\"", "\"\"") + "\"" else safe
    }
}
