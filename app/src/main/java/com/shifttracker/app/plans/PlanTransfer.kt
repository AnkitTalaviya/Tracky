package com.shifttracker.app.plans

import android.content.ContentResolver
import android.net.Uri
import androidx.room3.withWriteTransaction
import com.shifttracker.app.data.AppDatabase
import com.shifttracker.app.data.SettingsStore
import com.shifttracker.app.domain.ScheduleCalendar
import com.shifttracker.app.model.PlannedShift
import com.shifttracker.app.model.Schedule
import com.shifttracker.app.model.Workplace
import com.shifttracker.app.pay.PayRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.Clock
import java.time.ZoneId

/** What an import would add. Shown to the user before anything is changed. */
class ImportPreview(
    val contents: PlanContents,
    val newWorkplaces: Int,
    val newSchedules: Int,
    val newPlanned: Int,
) {
    val isEmpty: Boolean
        get() = newWorkplaces + newSchedules + newPlanned == 0 && !contents.hasRates
}

/**
 * Moves schedule and pay between phones.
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
    suspend fun text(): String {
        val now = clock.instant()
        val zone = ZoneId.systemDefault()
        return PlanFile.write(
            PlanContents(
                pay = settings.pay.first(),
                workplaces = database.workplaces().all(),
                schedules = database.schedules().all(),
                planned = database.plannedShifts().all()
                    .filter { ScheduleCalendar.occurrence(it, zone).end > now },
            ),
            now,
        )
    }

    /** Throws [PlanFileException] for an unsuitable file and [IOException] for an unreadable one. */
    suspend fun preview(file: Uri): ImportPreview {
        val text = withContext(Dispatchers.IO) {
            try {
                val stream = contentResolver.openInputStream(file)
                    ?: throw IOException("The file could not be opened")
                stream.use {
                    val bytes = ByteArray(LARGEST_FILE + 1)
                    var size = 0
                    while (size < bytes.size) {
                        val read = it.read(bytes, size, bytes.size - size)
                        if (read < 0) break
                        size += read
                    }
                    if (size > LARGEST_FILE) throw PlanFileException("The file is too large")
                    String(bytes, 0, size, Charsets.UTF_8)
                }
            } catch (e: SecurityException) {
                throw IOException("Access to the file was refused", e)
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
        }
        if (contents.hasRates) {
            pay.setCurrency(contents.pay.currency)
            contents.pay.hourlyRate?.let { pay.setStandardRate(it, keepEarlierPay = true) }
        }
        afterImport()
    }

    private class Additions(
        /** From IDs in the file to IDs on this phone. */
        val knownIds: Map<Long, Long>,
        val workplaces: List<Workplace>,
        val schedules: List<Schedule>,
        val planned: List<PlannedShift>,
    )

    private suspend fun additions(contents: PlanContents): Additions {
        val now = clock.instant()
        val zone = ZoneId.systemDefault()
        val existing = database.workplaces().all()
        val knownIds = contents.workplaces.mapNotNull { place ->
            existing.firstOrNull { it.name.equals(place.name, ignoreCase = true) }
                ?.let { place.id to it.id }
        }.toMap()
        val schedules = database.schedules().all()
            .map { listOf(it.workplaceId, it.days, it.startTime, it.endTime) }.toSet()
        val planned = database.plannedShifts().all()
            .map { listOf(it.workplaceId, it.date, it.startTime, it.endTime) }.toSet()
        return Additions(
            knownIds = knownIds,
            workplaces = contents.workplaces.filter { it.id !in knownIds },
            schedules = contents.schedules.filter {
                listOf(knownIds[it.workplaceId], it.days, it.startTime, it.endTime) !in schedules
            },
            planned = contents.planned.filter {
                // Null means "no workplace" here, so an unknown one must not look the same.
                val isNewPlace = it.workplaceId != null && it.workplaceId !in knownIds
                val key = listOf(knownIds[it.workplaceId], it.date, it.startTime, it.endTime)
                (isNewPlace || key !in planned) && ScheduleCalendar.occurrence(it, zone).end > now
            },
        )
    }

    private companion object {
        const val LARGEST_FILE = 2 * 1024 * 1024
    }
}
