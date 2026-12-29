package com.shifttracker.app.plans

import android.content.ContentResolver
import android.net.Uri
import androidx.room3.withWriteTransaction
import com.shifttracker.app.data.AppDatabase
import com.shifttracker.app.data.SettingsStore
import com.shifttracker.app.domain.ScheduleCalendar
import com.shifttracker.app.model.DayOff
import com.shifttracker.app.model.PlannedShift
import com.shifttracker.app.model.Schedule
import com.shifttracker.app.model.Workplace
import com.shifttracker.app.pay.PayRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId

/** What an import would add. Shown to the user before anything is changed. */
class ImportPreview(
    val contents: PlanContents,
    val newWorkplaces: Int,
    val newSchedules: Int,
    val newPlanned: Int,
    val newShifts: Int,
    val newDaysOff: Int,
) {
    val isEmpty: Boolean
        get() = newWorkplaces + newSchedules + newPlanned + newShifts + newDaysOff == 0 && !contents.hasRates
}

/**
 * Moves schedule and pay between phones, and makes and restores full backups.
 *
 * An import only adds: a workplace with a known name keeps its location, and entries that exist
 * already are skipped, so importing the same file twice changes nothing. Rates are the exception.
 * They are taken from the file, but shifts recorded so far keep their pay.
 */
class PlanTransfer(
    private val database: AppDatabase,
    private val settings: SettingsStore,
    private val pay: PayRepository,
    private val contentResolver: ContentResolver,
    private val afterImport: suspend () -> Unit,
    private val clock: Clock = Clock.systemUTC(),
) {
    /** @param withShifts makes a full backup. A shift that is still running is left out. */
    suspend fun text(withShifts: Boolean = false): String {
        return PlanFile.write(contents(withShifts), clock.instant())
    }

    suspend fun contents(withShifts: Boolean): PlanContents {
        val now = clock.instant()
        val zone = ZoneId.systemDefault()
        return PlanContents(
            pay = settings.pay.first(),
            workplaces = database.workplaces().all(),
            schedules = database.schedules().all(),
            planned = database.plannedShifts().all()
                .filter { ScheduleCalendar.occurrence(it, zone).end > now },
            shifts = if (withShifts) savedShifts() else null,
            daysOff = if (withShifts) savedDaysOff() else emptyList(),
        )
    }

    private suspend fun savedShifts(): List<SavedShift> {
        val rates = pay.currentRates()
        val changes = database.shifts().allChanges().groupBy { it.shiftId }
        return database.shifts().all().filter { !it.isActive }.map { shift ->
            // With its rate written down, a shift is worth the same whatever the other phone uses.
            val fixed = shift.copy(hourlyRate = rates.rateOf(shift), payRules = rates.rulesOf(shift))
            SavedShift(fixed, changes[shift.id].orEmpty())
        }
    }

    private suspend fun savedDaysOff(): List<DayOff> {
        val rates = pay.currentRates()
        val today = LocalDate.now()
        return database.daysOff().all()
            .map { if (it.date <= today) it.copy(hourlyRate = rates.rateOf(it)) else it }
    }

    /** From now on, the reminder to back up waits again. */
    suspend fun backupSaved() = settings.setBackupSaved(clock.instant())

    /** Throws [PlanFileException] for an unsuitable file and [IOException] for an unreadable one. */
    suspend fun preview(file: Uri): ImportPreview {
        val text = withContext(Dispatchers.IO) {
            try {
                val stream = contentResolver.openInputStream(file)
                    ?: throw IOException("The file could not be opened")
                stream.use {
                    val bytes = ByteArrayOutputStream()
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        val read = it.read(buffer)
                        if (read < 0) break
                        bytes.write(buffer, 0, read)
                        if (bytes.size() > LARGEST_FILE) {
                            throw PlanFileException("The file is too large")
                        }
                    }
                    bytes.toByteArray().decodeToString()
                }
            } catch (e: RuntimeException) {
                // Refused access, or a storage app that failed in its own way.
                throw IOException("The file could not be read", e)
            }
        }
        return preview(PlanFile.read(text))
    }

    suspend fun preview(contents: PlanContents): ImportPreview {
        val additions = additions(contents)
        return ImportPreview(
            contents,
            additions.workplaces.size,
            additions.schedules.size,
            additions.planned.size,
            additions.shifts.size,
            additions.daysOff.size,
        )
    }

    suspend fun import(contents: PlanContents) {
        database.withWriteTransaction {
            val additions = additions(contents)
            val ids = additions.knownIds.toMutableMap()
            val standard = settings.pay.first().hourlyRate
            for (place in contents.workplaces) {
                val known = ids[place.id]?.let { database.workplaces().get(it) } ?: continue
                val rate = place.hourlyRate ?: continue
                if (rate == known.hourlyRate) continue
                (known.hourlyRate ?: standard)?.let {
                    database.shifts().keepRateAtWorkplace(known.id, it)
                }
                database.workplaces().update(known.copy(hourlyRate = rate))
            }
            for (place in additions.workplaces) {
                ids[place.id] = database.workplaces().insert(place.copy(id = 0))
            }
            for (schedule in additions.schedules) {
                val workplaceId = ids.getValue(schedule.workplaceId)
                database.schedules().insert(schedule.copy(workplaceId = workplaceId))
            }
            for (planned in additions.planned) {
                val workplaceId = planned.workplaceId?.let { ids.getValue(it) }
                database.plannedShifts().insert(planned.copy(workplaceId = workplaceId))
            }
            val names = database.workplaces().all().associate { it.id to it.name }
            for (saved in additions.shifts) {
                val workplaceId = saved.shift.workplaceId?.let { ids.getValue(it) }
                val shift = saved.shift.copy(
                    workplaceId = workplaceId,
                    workplaceName = names[workplaceId] ?: saved.shift.workplaceName,
                )
                val id = database.shifts().insert(shift)
                database.shifts().insertChanges(saved.changes.map { it.copy(shiftId = id) })
            }
            database.daysOff().insert(
                additions.daysOff.map { day ->
                    val workplaceId = day.workplaceId?.let { ids.getValue(it) }
                    day.copy(workplaceId = workplaceId, workplaceName = names[workplaceId] ?: day.workplaceName)
                },
            )
        }
        if (contents.hasRates) {
            pay.setCurrency(contents.pay.currency)
            contents.pay.hourlyRate?.let { pay.setStandardRate(it, keepEarlierPay = true) }
            if (!contents.pay.rules.isOff) pay.setRules(contents.pay.rules, keepEarlierPay = true)
            if (contents.pay.period.isCustom) pay.setPeriod(contents.pay.period)
        }
        // These shifts are safe in the file they came from.
        if (contents.shifts != null) backupSaved()
        afterImport()
    }

    private class Additions(
        /** From IDs in the file to IDs on this phone. */
        val knownIds: Map<Long, Long>,
        val workplaces: List<Workplace>,
        val schedules: List<Schedule>,
        val planned: List<PlannedShift>,
        val shifts: List<SavedShift>,
        val daysOff: List<DayOff>,
    )

    private fun Schedule.key(workplaceId: Long?) =
        listOf(workplaceId, days, startTime, endTime, firstDate, lastDate)

    private suspend fun additions(contents: PlanContents): Additions {
        val now = clock.instant()
        val zone = ZoneId.systemDefault()
        val existing = database.workplaces().all()
        val knownIds = contents.workplaces.mapNotNull { place ->
            existing.firstOrNull { it.name.equals(place.name, ignoreCase = true) }
                ?.let { place.id to it.id }
        }.toMap()
        val schedules = database.schedules().all()
            .map { it.key(it.workplaceId) }.toSet()
        val planned = database.plannedShifts().all()
            .map { listOf(it.workplaceId, it.date, it.startTime, it.endTime) }.toSet()
        // A shift that was corrected after the backup still has its start or its end in common.
        val recorded = database.shifts().all()
        val spans = recorded.map { it.start.at to it.end?.at }.toSet()
        val starts = recorded.map { it.workplaceId to it.start.at }.toSet()
        val datesOff = database.daysOff().all().map { it.date }.toSet()
        val ends = recorded.mapNotNull { shift -> shift.end?.let { shift.workplaceId to it.at } }.toSet()
        return Additions(
            knownIds = knownIds,
            workplaces = contents.workplaces.filter { it.id !in knownIds },
            schedules = contents.schedules.filter {
                it.key(knownIds[it.workplaceId]) !in schedules
            },
            planned = contents.planned.filter {
                // Null means "no workplace" here, so an unknown one must not look the same.
                val isNewPlace = it.workplaceId != null && it.workplaceId !in knownIds
                val key = listOf(knownIds[it.workplaceId], it.date, it.startTime, it.endTime)
                (isNewPlace || key !in planned) && ScheduleCalendar.occurrence(it, zone).end > now
            },
            shifts = contents.shifts.orEmpty().filter { (shift, _) ->
                val isNewPlace = shift.workplaceId != null && shift.workplaceId !in knownIds
                val place = knownIds[shift.workplaceId]
                (shift.start.at to shift.end?.at) !in spans && (
                    isNewPlace ||
                        (place to shift.start.at) !in starts &&
                        (shift.end == null || (place to shift.end.at) !in ends)
                    )
            },
            daysOff = contents.daysOff.filter { it.date !in datesOff },
        )
    }

    private companion object {
        const val LARGEST_FILE = 32 * 1024 * 1024
    }
}
