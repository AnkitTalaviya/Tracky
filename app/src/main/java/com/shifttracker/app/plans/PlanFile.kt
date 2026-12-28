package com.shifttracker.app.plans

import com.shifttracker.app.domain.Money
import com.shifttracker.app.domain.PaySettings
import com.shifttracker.app.model.PlannedShift
import com.shifttracker.app.model.ReminderKind
import com.shifttracker.app.model.Schedule
import com.shifttracker.app.model.Workplace
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.time.DateTimeException
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.util.Currency
import java.util.Locale

/** Workplaces, schedules, planned shifts and rates, as read from a file. IDs count within the file. */
data class PlanContents(
    val pay: PaySettings,
    val workplaces: List<Workplace>,
    val schedules: List<Schedule>,
    val planned: List<PlannedShift>,
) {
    val hasRates: Boolean
        get() = pay.hourlyRate != null || workplaces.any { it.hourlyRate != null }
}

/** The file is not a plan of this app, is damaged, or holds impossible values. */
class PlanFileException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * The file format for moving schedule and pay to another phone. Recorded shifts are not part of it.
 *
 * Reading is strict: a file with one impossible value is refused as a whole, so that an import never
 * ends up half-done.
 */
object PlanFile {
    private const val FORMAT = "shift-tracker-plan"
    private const val VERSION = 1
    private const val LONGEST_NAME = 200
    private const val LONGEST_NOTE = 10_000
    private const val MOST_ENTRIES = 5_000
    private const val MINUTES_PER_DAY = 24 * 60
    const val LONGEST_REMINDER_MINUTES = 30 * MINUTES_PER_DAY

    private val json = Json {
        prettyPrint = true
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    fun write(contents: PlanContents, now: Instant): String = json.encodeToString(
        FileRecord(
            format = FORMAT,
            version = VERSION,
            exportedAt = now.toString(),
            currency = contents.pay.currency.currencyCode,
            hourlyRate = contents.pay.hourlyRate?.let(::rate),
            workplaces = contents.workplaces.map {
                WorkplaceRecord(
                    it.id, it.name, it.latitude, it.longitude, it.radiusMeters,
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
                )
            },
            plannedShifts = contents.planned.map {
                PlannedRecord(
                    it.workplaceId,
                    it.date.toString(),
                    it.startTime.toString(),
                    it.endTime.toString(),
                    it.notes,
                    it.reminderMinutes,
                    it.reminderKind.name.lowercase(Locale.ROOT),
                )
            },
        ),
    )

    /** Throws [PlanFileException] if anything in the file is wrong. */
    fun read(text: String): PlanContents {
        val file = try {
            json.decodeFromString<FileRecord>(text.removePrefix("\uFEFF"))
        } catch (e: SerializationException) {
            throw PlanFileException("Not a plan file", e)
        }
        check(file.format == FORMAT) { "Unknown format" }
        check(file.version == VERSION) { "Unknown version ${file.version}" }
        val count = file.workplaces.size + file.schedules.size + file.plannedShifts.size
        check(count <= MOST_ENTRIES) { "Too many entries" }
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
        )
    }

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
            date = LocalDate.parse(record.date),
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
