package com.shifttracker.app.export

import com.shifttracker.app.domain.Money
import com.shifttracker.app.domain.PayRates
import com.shifttracker.app.model.DayOff
import com.shifttracker.app.model.Shift
import com.shifttracker.app.model.ShiftChange
import com.shifttracker.app.model.ShiftTime
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * The complete shift history, including what the location events said and every later change.
 *
 * Local times carry their UTC offset. Raise [VERSION] if a field is renamed or changes its meaning.
 */
object JsonExport {

    private const val VERSION = 1

    private val json = Json {
        prettyPrint = true
        encodeDefaults = true
    }

    /** @param rates null leaves out what the days off were paid. */
    fun write(
        shifts: List<ExportedShift>,
        now: Instant,
        daysOff: List<DayOff> = emptyList(),
        rates: PayRates? = null,
    ): String = json.encodeToString(
        ExportFile(
            format = "shift-tracker-export",
            version = VERSION,
            exportedAt = now.toString(),
            shifts = shifts.map { record(it, now) },
            daysOff = daysOff.sortedBy { it.date }.map { day ->
                DayOffRecord(
                    date = day.date.toString(),
                    kind = day.kind.name.lowercase(),
                    workplace = day.workplaceName,
                    paidMinutes = day.paidMinutes,
                    pay = rates?.payOf(day)?.let { Money.toDecimal(it).toPlainString() },
                    currency = rates?.payOf(day)?.let { rates.currency.currencyCode },
                )
            },
        ),
    )

    private fun record(exported: ExportedShift, now: Instant): ShiftRecord {
        val shift = exported.shift
        return ShiftRecord(
            id = shift.id,
            workplace = shift.workplaceName,
            status = status(shift),
            timeZone = shift.zone.id,
            start = record(shift.start, shift.zone),
            end = shift.end?.let { record(it, shift.zone) },
            durationMinutes = if (shift.end == null) null else shift.duration(now)?.toMinutes(),
            hourlyRate = exported.rate?.let { Money.toDecimal(it).toPlainString() },
            pay = exported.pay?.let { Money.toDecimal(it).toPlainString() },
            currency = exported.currency,
            unpaidBreakMinutes = shift.breakMinutes,
            extraPay = exported.extra?.let { Money.toDecimal(it).toPlainString() },
            extraPercent = shift.extraPercent?.let { Money.toDecimal(it).toPlainString() },
            toCheck = exported.reasons.map { it.name.lowercase() },
            notes = shift.notes,
            changes = exported.changes.map(::record),
        )
    }

    private fun status(shift: Shift): String = when {
        shift.isActive -> "running"
        shift.isEndMissing -> "end_unknown"
        else -> "ended"
    }

    private fun record(time: ShiftTime, zone: ZoneId) = TimeRecord(
        savedTime = local(time.at, zone),
        source = time.source.name.lowercase(),
        eventDetectedAt = time.detectedAt?.let { local(it, zone) },
        eventReceivedAt = time.receivedAt?.let { local(it, zone) },
        needsReview = time.needsReview,
    )

    private fun record(change: ShiftChange) = ChangeRecord(
        changedAt = change.changedAt.toString(),
        kind = change.kind.name.lowercase(),
        from = change.oldValue,
        to = change.newValue,
    )

    private fun local(instant: Instant, zone: ZoneId): String =
        DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(instant.atZone(zone))

    @Serializable
    private data class ExportFile(
        val format: String,
        val version: Int,
        val exportedAt: String,
        val shifts: List<ShiftRecord>,
        val daysOff: List<DayOffRecord>,
    )

    @Serializable
    private data class DayOffRecord(
        val date: String,
        /** "vacation", "sick" or "holiday" */
        val kind: String,
        val workplace: String?,
        val paidMinutes: Int,
        val pay: String?,
        val currency: String?,
    )

    @Serializable
    private data class ShiftRecord(
        val id: Long,
        val workplace: String?,
        val status: String,
        val timeZone: String,
        val start: TimeRecord,
        val end: TimeRecord?,
        val durationMinutes: Long?,
        /** Decimal numbers as text, so that no program rounds them. */
        val hourlyRate: String?,
        /** Includes the extra pay. */
        val pay: String?,
        val currency: String?,
        val unpaidBreakMinutes: Int,
        val extraPay: String?,
        val extraPercent: String?,
        val toCheck: List<String>,
        val notes: String,
        val changes: List<ChangeRecord>,
    )

    @Serializable
    private data class TimeRecord(
        val savedTime: String,
        /** "automatic" is an estimate based on the phone's location. */
        val source: String,
        val eventDetectedAt: String?,
        val eventReceivedAt: String?,
        val needsReview: Boolean,
    )

    @Serializable
    private data class ChangeRecord(
        val changedAt: String,
        val kind: String,
        val from: String?,
        val to: String?,
    )
}
