package com.shifttracker.app.plans

import com.shifttracker.app.domain.Money
import com.shifttracker.app.domain.PayPeriod
import com.shifttracker.app.domain.PayRules
import com.shifttracker.app.domain.PaySettings
import com.shifttracker.app.model.ChangeKind
import com.shifttracker.app.model.DayOff
import com.shifttracker.app.model.DayOffKind
import com.shifttracker.app.model.PlannedShift
import com.shifttracker.app.model.ReminderKind
import com.shifttracker.app.model.Schedule
import com.shifttracker.app.model.Shift
import com.shifttracker.app.model.ShiftChange
import com.shifttracker.app.model.ShiftTime
import com.shifttracker.app.model.TimeSource
import com.shifttracker.app.model.Workplace
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.time.DateTimeException
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.Currency
import java.util.Locale

/** A finished shift with its edit history. */
data class SavedShift(val shift: Shift, val changes: List<ShiftChange>)

/** Workplaces, schedules, planned shifts and rates, as read from a file. IDs count within the file. */
data class PlanContents(
    val pay: PaySettings,
    val workplaces: List<Workplace>,
    val schedules: List<Schedule>,
    val planned: List<PlannedShift>,
    /** The recorded shifts, if this is a full backup. Null for schedule and pay alone. */
    val shifts: List<SavedShift>? = null,
    val daysOff: List<DayOff> = emptyList(),
) {
    val hasRates: Boolean
        get() = pay.hourlyRate != null || workplaces.any { it.hourlyRate != null } ||
            !pay.rules.isOff || pay.period.isCustom
}

/** The file is not a plan of this app, is damaged, or holds impossible values. */
class PlanFileException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * The file format for schedule and pay, and for full backups, which hold the recorded shifts as well.
 *
 * The two have different format names, so an app that knows only the first kind refuses a backup
 * instead of silently leaving out the shifts.
 *
 * Reading is strict: a file with one impossible value is refused as a whole, so that an import never
 * ends up half-done.
 */
object PlanFile {
    private const val FORMAT = "shift-tracker-plan"
    private const val BACKUP_FORMAT = "shift-tracker-backup"
    private const val VERSION = 1
    /** The editors stop here too. Longer texts from older versions are cut when written. */
    const val LONGEST_NAME = 200
    const val LONGEST_NOTE = 10_000
    private const val MOST_ENTRIES = 5_000
    private const val MOST_SHIFTS = 50_000
    private val POSSIBLE_TIMES =
        Instant.parse("1970-01-01T00:00:00Z")..Instant.parse("2200-01-01T00:00:00Z")
    /** Days far outside these would break the calculations that turn them into moments. */
    private val POSSIBLE_DATES = LocalDate.of(1970, 1, 1)..LocalDate.of(2200, 1, 1)
    private const val MINUTES_PER_DAY = 24 * 60
    const val LONGEST_REMINDER_MINUTES = 30 * MINUTES_PER_DAY

    private val json = Json {
        prettyPrint = true
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    fun write(contents: PlanContents, now: Instant): String = json.encodeToString(
        FileRecord(
            format = if (contents.shifts == null) FORMAT else BACKUP_FORMAT,
            version = VERSION,
            exportedAt = now.toString(),
            currency = contents.pay.currency.currencyCode,
            hourlyRate = contents.pay.hourlyRate?.let(::rate),
            workplaces = contents.workplaces.map {
                WorkplaceRecord(
                    it.id, it.name.take(LONGEST_NAME), it.latitude, it.longitude, it.radiusMeters,
                    it.hourlyRate?.let(::rate),
                )
            },
            schedules = contents.schedules.map {
                ScheduleRecord(
                    it.workplaceId,
                    it.days.sorted().map { day -> day.name.lowercase(Locale.ROOT) },
                    it.startTime.toString(),
                    it.endTime.toString(),
                    it.windowBeforeMinutes,
                    it.windowAfterMinutes,
                    it.firstDate?.toString(),
                    it.lastDate?.toString(),
                    it.skippedDates.sorted().map(LocalDate::toString),
                )
            },
            plannedShifts = contents.planned.map {
                PlannedRecord(
                    it.workplaceId,
                    it.date.toString(),
                    it.startTime.toString(),
                    it.endTime.toString(),
                    it.notes.take(LONGEST_NOTE),
                    it.reminderMinutes,
                    it.reminderKind.name.lowercase(Locale.ROOT),
                )
            },
            shifts = contents.shifts?.map(::record),
            daysOff = contents.daysOff.map {
                DayOffRecord(
                    it.date.toString(), it.kind.name.lowercase(Locale.ROOT), it.paidMinutes,
                    it.workplaceId, it.workplaceName?.take(LONGEST_NAME), it.hourlyRate?.let(::rate), it.batch,
                )
            },
            extraPayRules = contents.pay.rules.toText(),
            payPeriod = contents.pay.period.toText(),
        ),
    )

    private fun record(saved: SavedShift): ShiftRecord {
        val shift = saved.shift
        return ShiftRecord(
            workplaceId = shift.workplaceId,
            workplace = shift.workplaceName?.take(LONGEST_NAME),
            timeZone = shift.zone.id,
            start = record(shift.start),
            end = shift.end?.let(::record),
            scheduledEnd = shift.scheduledEnd?.toString(),
            notes = shift.notes.take(LONGEST_NOTE),
            hourlyRate = shift.hourlyRate?.let(::rate),
            breakMinutes = shift.breakMinutes,
            extraPercent = shift.extraPercent?.let(::rate),
            extraAmount = shift.extraAmount?.let(::rate),
            extraPayRules = shift.payRules?.toText(),
            changes = saved.changes.map {
                ChangeRecord(
                    it.changedAt.toString(),
                    it.kind.name.lowercase(Locale.ROOT),
                    it.oldValue,
                    it.newValue,
                )
            },
        )
    }

    private fun record(time: ShiftTime) = TimeRecord(
        at = time.at.toString(),
        source = time.source.name.lowercase(Locale.ROOT),
        detectedAt = time.detectedAt?.toString(),
        receivedAt = time.receivedAt?.toString(),
        needsReview = time.needsReview,
    )

    /** Throws [PlanFileException] if anything in the file is wrong. */
    fun read(text: String): PlanContents {
        val file = try {
            json.decodeFromString<FileRecord>(text.removePrefix("\uFEFF"))
        } catch (e: SerializationException) {
            throw PlanFileException("Not a plan file", e)
        }
        check(file.format == if (file.shifts == null) FORMAT else BACKUP_FORMAT) { "Unknown format" }
        check(file.version == VERSION) { "Unknown version ${file.version}" }
        val count = file.workplaces.size + file.schedules.size + file.plannedShifts.size
        check(file.daysOff.size <= MOST_SHIFTS) { "Too many days off" }
        check(count <= MOST_ENTRIES) { "Too many entries" }
        check(file.shifts.orEmpty().size <= MOST_SHIFTS) { "Too many shifts" }
        return try {
            contents(file)
        } catch (e: DateTimeException) {
            throw PlanFileException("Invalid date or time", e)
        } catch (e: IllegalArgumentException) {
            throw PlanFileException("Invalid value", e)
        }
    }

    private fun contents(file: FileRecord): PlanContents {
        val workplaces = file.workplaces.map(::workplace)
        val ids = workplaces.map { it.id }.toSet()
        check(ids.size == workplaces.size) { "Two workplaces share an ID" }
        return PlanContents(
            pay = PaySettings(
                hourlyRate = file.hourlyRate?.let(::readRate),
                currency = Currency.getInstance(file.currency),
                rules = file.extraPayRules?.let(::rules) ?: PayRules.OFF,
                period = file.payPeriod?.let {
                    PayPeriod.parse(it) ?: throw PlanFileException("Invalid pay period")
                } ?: PayPeriod(),
            ),
            workplaces = workplaces,
            schedules = file.schedules.map { record ->
                check(record.workplaceId in ids) { "Unknown workplace" }
                schedule(record)
            },
            planned = file.plannedShifts.map { record ->
                check(record.workplaceId == null || record.workplaceId in ids) { "Unknown workplace" }
                planned(record)
            },
            shifts = file.shifts?.map { record ->
                check(record.workplaceId == null || record.workplaceId in ids) { "Unknown workplace" }
                saved(record)
            },
            daysOff = file.daysOff.map { record ->
                check(record.workplaceId == null || record.workplaceId in ids) { "Unknown workplace" }
                dayOff(record)
            }.also { days ->
                check(days.distinctBy { it.date }.size == days.size) { "Two entries for one day off" }
            },
        )
    }

    private fun rules(text: String): PayRules =
        PayRules.parse(text) ?: throw PlanFileException("Invalid rules for extra pay")

    private fun dayOff(record: DayOffRecord): DayOff {
        check(record.paidMinutes in 0..MINUTES_PER_DAY) { "Invalid paid time" }
        check((record.workplace?.length ?: 0) <= LONGEST_NAME) { "Invalid name" }
        return DayOff(
            date = date(record.date),
            kind = DayOffKind.valueOf(record.kind.uppercase(Locale.ROOT)),
            paidMinutes = record.paidMinutes,
            workplaceId = record.workplaceId,
            workplaceName = record.workplace,
            hourlyRate = record.hourlyRate?.let(::readRate),
            batch = record.batch,
        )
    }

    private fun saved(record: ShiftRecord): SavedShift {
        check(record.notes.length <= LONGEST_NOTE) { "Notes too long" }
        check((record.workplace?.length ?: 0) <= LONGEST_NAME) { "Invalid name" }
        check(record.breakMinutes in 0..MINUTES_PER_DAY) { "Invalid break" }
        check(record.extraPercent == null || record.extraAmount == null) { "Two kinds of extra pay" }
        val start = shiftTime(record.start)
        val end = record.end?.let(::shiftTime)
        check(end == null || end.at >= start.at) { "The end is before the start" }
        return SavedShift(
            Shift(
                workplaceId = record.workplaceId,
                workplaceName = record.workplace,
                zone = ZoneId.of(record.timeZone),
                start = start,
                end = end,
                activeSlot = null,
                scheduledEnd = record.scheduledEnd?.let(::instant),
                notes = record.notes,
                hourlyRate = record.hourlyRate?.let(::readRate),
                breakMinutes = record.breakMinutes,
                extraPercent = record.extraPercent?.let(::readRate),
                extraAmount = record.extraAmount?.let(::readRate),
                payRules = record.extraPayRules?.let(::rules),
            ),
            record.changes.map(::change),
        )
    }

    private fun shiftTime(record: TimeRecord) = ShiftTime(
        at = instant(record.at),
        source = TimeSource.valueOf(record.source.uppercase(Locale.ROOT)),
        detectedAt = record.detectedAt?.let(::instant),
        receivedAt = record.receivedAt?.let(::instant),
        needsReview = record.needsReview,
    )

    private fun change(record: ChangeRecord): ShiftChange {
        val kind = ChangeKind.valueOf(record.kind.uppercase(Locale.ROOT))
        if (kind == ChangeKind.START || kind == ChangeKind.END || kind == ChangeKind.REOPENED) {
            // The editor shows these as times.
            listOfNotNull(record.old, record.new).forEach(::instant)
        }
        return ShiftChange(
            shiftId = 0,
            changedAt = instant(record.at),
            kind = kind,
            oldValue = record.old,
            newValue = record.new,
        )
    }

    private fun instant(text: String): Instant = Instant.parse(text)
        .also { check(it in POSSIBLE_TIMES) { "Impossible time" } }

    private fun date(text: String): LocalDate = LocalDate.parse(text)
        .also { check(it in POSSIBLE_DATES) { "Impossible date" } }

    private fun workplace(record: WorkplaceRecord): Workplace {
        check(record.id > 0) { "Invalid ID" }
        check(record.name.isNotBlank() && record.name.length <= LONGEST_NAME) { "Invalid name" }
        // Written this way round, NaN fails too.
        check(record.latitude >= -90 && record.latitude <= 90) { "Invalid latitude" }
        check(record.longitude >= -180 && record.longitude <= 180) { "Invalid longitude" }
        check(record.radiusMeters in Workplace.MIN_RADIUS_METERS..Workplace.MAX_RADIUS_METERS) {
            "Invalid radius"
        }
        return Workplace(
            id = record.id,
            name = record.name.trim(),
            latitude = record.latitude,
            longitude = record.longitude,
            radiusMeters = record.radiusMeters,
            hourlyRate = record.hourlyRate?.let(::readRate),
        )
    }

    private fun schedule(record: ScheduleRecord): Schedule {
        check(record.days.isNotEmpty()) { "No days" }
        check(record.windowBeforeMinutes in 0..MINUTES_PER_DAY) { "Invalid window" }
        check(record.windowAfterMinutes == null || record.windowAfterMinutes in 0..MINUTES_PER_DAY) {
            "Invalid window"
        }
        return Schedule(
            workplaceId = record.workplaceId,
            days = record.days.map { DayOfWeek.valueOf(it.uppercase(Locale.ROOT)) }.toSet(),
            startTime = time(record.start),
            endTime = time(record.end),
            windowBeforeMinutes = record.windowBeforeMinutes,
            windowAfterMinutes = record.windowAfterMinutes,
            firstDate = record.firstDate?.let(::date),
            lastDate = record.lastDate?.let(::date),
            skippedDates = record.skippedDates.map(::date).toSet(),
        )
    }

    private fun planned(record: PlannedRecord): PlannedShift {
        check(record.notes.length <= LONGEST_NOTE) { "Notes too long" }
        check(
            record.reminderMinutes == null ||
                record.reminderMinutes in 0..LONGEST_REMINDER_MINUTES,
        ) { "Invalid reminder" }
        return PlannedShift(
            workplaceId = record.workplaceId,
            date = date(record.date),
            startTime = time(record.start),
            endTime = time(record.end),
            notes = record.notes,
            reminderMinutes = record.reminderMinutes,
            reminderKind = ReminderKind.valueOf(record.reminderKind.uppercase(Locale.ROOT)),
        )
    }

    /** The app works in whole minutes. */
    private fun time(text: String): LocalTime = LocalTime.parse(text).withSecond(0).withNano(0)

    private fun rate(amount: Long): String = Money.toDecimal(amount).stripTrailingZeros().toPlainString()

    private fun readRate(text: String): Long = Money.parseRate(text, Locale.ROOT)
        ?: throw PlanFileException("Invalid hourly rate")

    private inline fun check(condition: Boolean, message: () -> String) {
        if (!condition) throw PlanFileException(message())
    }

    @Serializable
    private data class FileRecord(
        val format: String,
        val version: Int,
        val exportedAt: String? = null,
        val currency: String,
        /** The standard rate, in [currency] per hour. */
        val hourlyRate: String? = null,
        val workplaces: List<WorkplaceRecord> = emptyList(),
        val schedules: List<ScheduleRecord> = emptyList(),
        val plannedShifts: List<PlannedRecord> = emptyList(),
        /** Only in a backup. */
        val shifts: List<ShiftRecord>? = null,
        val daysOff: List<DayOffRecord> = emptyList(),
        /** Written as [PayRules.toText] and [PayPeriod.toText] do. */
        val extraPayRules: String? = null,
        val payPeriod: String? = null,
    )

    @Serializable
    private data class DayOffRecord(
        val date: String,
        val kind: String,
        val paidMinutes: Int,
        val workplaceId: Long? = null,
        val workplace: String? = null,
        val hourlyRate: String? = null,
        /** The same for days entered together. */
        val batch: Long = 0,
    )

    @Serializable
    private data class ShiftRecord(
        val workplaceId: Long? = null,
        val workplace: String? = null,
        val timeZone: String,
        val start: TimeRecord,
        val end: TimeRecord? = null,
        val scheduledEnd: String? = null,
        val notes: String = "",
        val hourlyRate: String? = null,
        val breakMinutes: Int = 0,
        val extraPercent: String? = null,
        val extraAmount: String? = null,
        val extraPayRules: String? = null,
        val changes: List<ChangeRecord> = emptyList(),
    )

    @Serializable
    private data class TimeRecord(
        val at: String,
        val source: String,
        val detectedAt: String? = null,
        val receivedAt: String? = null,
        val needsReview: Boolean = false,
    )

    @Serializable
    private data class ChangeRecord(
        val at: String,
        val kind: String,
        val old: String? = null,
        val new: String? = null,
    )

    @Serializable
    private data class WorkplaceRecord(
        val id: Long,
        val name: String,
        val latitude: Double,
        val longitude: Double,
        val radiusMeters: Int = Workplace.DEFAULT_RADIUS_METERS,
        val hourlyRate: String? = null,
    )

    @Serializable
    private data class ScheduleRecord(
        val workplaceId: Long,
        val days: List<String>,
        val start: String,
        val end: String,
        val windowBeforeMinutes: Int = Schedule.DEFAULT_WINDOW_BEFORE_MINUTES,
        val windowAfterMinutes: Int? = null,
        val firstDate: String? = null,
        val lastDate: String? = null,
        val skippedDates: List<String> = emptyList(),
    )

    @Serializable
    private data class PlannedRecord(
        val workplaceId: Long? = null,
        val date: String,
        val start: String,
        val end: String,
        val notes: String = "",
        val reminderMinutes: Int? = null,
        val reminderKind: String = "notification",
    )
}
