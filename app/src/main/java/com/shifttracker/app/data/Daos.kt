package com.shifttracker.app.data

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import androidx.room3.Update
import androidx.room3.Upsert
import com.shifttracker.app.domain.PayRules
import com.shifttracker.app.model.DayOff
import com.shifttracker.app.model.PendingEnd
import com.shifttracker.app.model.PlannedShift
import com.shifttracker.app.model.Schedule
import com.shifttracker.app.model.Shift
import com.shifttracker.app.model.ShiftChange
import com.shifttracker.app.model.TrackingLogEntry
import com.shifttracker.app.model.UnansweredVisit
import com.shifttracker.app.model.WaitingArrival
import com.shifttracker.app.model.Workplace
import com.shifttracker.app.model.WorkplaceMonitoring
import kotlinx.coroutines.flow.Flow
import java.time.Instant
import java.time.LocalDate

@Dao
interface WorkplaceDao {
    @Query("SELECT * FROM workplaces ORDER BY name COLLATE NOCASE, id")
    fun observeAll(): Flow<List<Workplace>>

    @Query("SELECT * FROM workplaces ORDER BY name COLLATE NOCASE, id")
    suspend fun all(): List<Workplace>

    @Query("SELECT * FROM workplaces WHERE id = :id")
    suspend fun get(id: Long): Workplace?

    @Insert
    suspend fun insert(workplace: Workplace): Long

    @Update
    suspend fun update(workplace: Workplace)

    @Query("DELETE FROM workplaces WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface ScheduleDao {
    @Query("SELECT * FROM schedules ORDER BY startTime, id")
    fun observeAll(): Flow<List<Schedule>>

    @Query("SELECT * FROM schedules ORDER BY startTime, id")
    suspend fun all(): List<Schedule>

    @Query("SELECT * FROM schedules WHERE workplaceId = :workplaceId ORDER BY startTime, id")
    suspend fun forWorkplace(workplaceId: Long): List<Schedule>

    @Query("SELECT * FROM schedules WHERE id = :id")
    suspend fun get(id: Long): Schedule?

    @Insert
    suspend fun insert(schedule: Schedule): Long

    @Update
    suspend fun update(schedule: Schedule)

    @Query("DELETE FROM schedules WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface ShiftDao {
    @Query("SELECT * FROM shifts ORDER BY startAt DESC, id DESC")
    fun observeAll(): Flow<List<Shift>>

    @Query("SELECT * FROM shifts ORDER BY startAt DESC, id DESC")
    suspend fun all(): List<Shift>

    @Query("SELECT * FROM shifts WHERE activeSlot IS NOT NULL")
    fun observeActive(): Flow<Shift?>

    @Query("SELECT * FROM shifts WHERE activeSlot IS NOT NULL")
    suspend fun active(): Shift?

    @Query("SELECT * FROM shifts WHERE id = :id")
    suspend fun get(id: Long): Shift?

    @Query("SELECT * FROM shifts WHERE endAt IS NOT NULL ORDER BY endAt DESC LIMIT 1")
    suspend fun lastFinished(): Shift?

    @Insert
    suspend fun insert(shift: Shift): Long

    @Update
    suspend fun update(shift: Shift)

    @Query("DELETE FROM shifts WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("UPDATE shifts SET workplaceName = :name WHERE workplaceId = :workplaceId")
    suspend fun renameWorkplace(workplaceId: Long, name: String)

    // The two queries below keep the pay of earlier shifts when a rate changes.
    @Query(
        "UPDATE shifts SET hourlyRate = :rate WHERE workplaceId = :workplaceId " +
            "AND hourlyRate IS NULL AND activeSlot IS NULL",
    )
    suspend fun keepRateAtWorkplace(workplaceId: Long, rate: Long)

    @Query(
        "UPDATE shifts SET hourlyRate = :rate WHERE hourlyRate IS NULL AND activeSlot IS NULL " +
            "AND (workplaceId IS NULL OR workplaceId IN " +
            "(SELECT id FROM workplaces WHERE hourlyRate IS NULL))",
    )
    suspend fun keepStandardRate(rate: Long)

    @Query("UPDATE shifts SET payRules = :rules WHERE payRules IS NULL AND activeSlot IS NULL")
    suspend fun keepRules(rules: PayRules)

    @Insert
    suspend fun insertChanges(changes: List<ShiftChange>)

    @Query("SELECT * FROM shift_changes WHERE shiftId = :shiftId ORDER BY changedAt, id")
    suspend fun changesOf(shiftId: Long): List<ShiftChange>

    @Query("SELECT * FROM shift_changes ORDER BY changedAt, id")
    suspend fun allChanges(): List<ShiftChange>
}

@Dao
interface PlannedShiftDao {
    @Query("SELECT * FROM planned_shifts ORDER BY date, startTime, id")
    fun observeAll(): Flow<List<PlannedShift>>

    @Query("SELECT * FROM planned_shifts ORDER BY date, startTime, id")
    suspend fun all(): List<PlannedShift>

    @Query("SELECT * FROM planned_shifts WHERE workplaceId = :workplaceId ORDER BY date, startTime, id")
    suspend fun forWorkplace(workplaceId: Long): List<PlannedShift>

    @Query("SELECT * FROM planned_shifts WHERE id = :id")
    suspend fun get(id: Long): PlannedShift?

    @Insert
    suspend fun insert(planned: PlannedShift): Long

    @Update
    suspend fun update(planned: PlannedShift)

    @Query("UPDATE planned_shifts SET reminderHandledAt = :at WHERE id = :id")
    suspend fun markReminderHandled(id: Long, at: Instant)

    @Query("DELETE FROM planned_shifts WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface DayOffDao {
    @Query("SELECT * FROM days_off ORDER BY date DESC")
    fun observeAll(): Flow<List<DayOff>>

    @Query("SELECT * FROM days_off ORDER BY date DESC")
    suspend fun all(): List<DayOff>

    @Query("SELECT * FROM days_off WHERE id = :id")
    suspend fun get(id: Long): DayOff?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(days: List<DayOff>)

    @Query("DELETE FROM days_off WHERE id IN (:ids)")
    suspend fun delete(ids: List<Long>)

    @Query("UPDATE days_off SET workplaceName = :name WHERE workplaceId = :workplaceId")
    suspend fun renameWorkplace(workplaceId: Long, name: String)

    // As for shifts: a new rate does not change what earlier days were paid.
    @Query(
        "UPDATE days_off SET hourlyRate = :rate WHERE workplaceId = :workplaceId " +
            "AND hourlyRate IS NULL AND date <= :today",
    )
    suspend fun keepRateAtWorkplace(workplaceId: Long, rate: Long, today: LocalDate)

    @Query(
        "UPDATE days_off SET hourlyRate = :rate WHERE hourlyRate IS NULL AND date <= :today " +
            "AND (workplaceId IS NULL OR workplaceId IN " +
            "(SELECT id FROM workplaces WHERE hourlyRate IS NULL))",
    )
    suspend fun keepStandardRate(rate: Long, today: LocalDate)
}

@Dao
interface TrackingDao {
    @Query("SELECT * FROM workplace_monitoring")
    fun observeMonitoring(): Flow<List<WorkplaceMonitoring>>

    @Query("SELECT * FROM workplace_monitoring")
    suspend fun allMonitoring(): List<WorkplaceMonitoring>

    @Query("SELECT * FROM workplace_monitoring WHERE workplaceId = :workplaceId")
    suspend fun monitoring(workplaceId: Long): WorkplaceMonitoring?

    @Upsert
    suspend fun saveMonitoring(monitoring: WorkplaceMonitoring)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addMonitoringIfMissing(monitoring: List<WorkplaceMonitoring>)

    // Registration touches only its own columns, so it can never overwrite an event that is being
    // handled at the same time.
    @Query(
        "UPDATE workplace_monitoring SET registeredSignature = NULL, awaitingFirstReport = 1 " +
            "WHERE workplaceId IN (:workplaceIds)",
    )
    suspend fun expectFirstReport(workplaceIds: List<Long>)

    @Query(
        "UPDATE workplace_monitoring SET registeredSignature = :signature " +
            "WHERE workplaceId = :workplaceId",
    )
    suspend fun markRegistered(workplaceId: Long, signature: String)

    @Query("UPDATE workplace_monitoring SET registeredSignature = NULL")
    suspend fun markAllUnregistered()

    @Query("SELECT * FROM pending_ends LIMIT 1")
    fun observePendingEnd(): Flow<PendingEnd?>

    @Query("SELECT * FROM pending_ends LIMIT 1")
    suspend fun pendingEnd(): PendingEnd?

    @Upsert
    suspend fun savePendingEnd(pendingEnd: PendingEnd)

    @Query("DELETE FROM pending_ends")
    suspend fun clearPendingEnd()

    @Query("SELECT * FROM waiting_arrivals ORDER BY arrivedAt DESC")
    fun observeArrivals(): Flow<List<WaitingArrival>>

    @Query("SELECT * FROM waiting_arrivals ORDER BY arrivedAt DESC")
    suspend fun arrivals(): List<WaitingArrival>

    @Query("SELECT * FROM waiting_arrivals WHERE workplaceId = :workplaceId")
    suspend fun arrival(workplaceId: Long): WaitingArrival?

    @Upsert
    suspend fun saveArrival(arrival: WaitingArrival)

    @Query("DELETE FROM waiting_arrivals WHERE workplaceId = :workplaceId")
    suspend fun deleteArrival(workplaceId: Long)

    /** Visits the user has been asked about. The others may still be continued or forgotten. */
    @Query("SELECT * FROM unanswered_visits WHERE askAt IS NULL ORDER BY arrivedAt DESC")
    fun observeAskedVisits(): Flow<List<UnansweredVisit>>

    @Query("SELECT * FROM unanswered_visits ORDER BY arrivedAt")
    suspend fun visits(): List<UnansweredVisit>

    @Upsert
    suspend fun saveVisit(visit: UnansweredVisit)

    @Query("DELETE FROM unanswered_visits WHERE id = :id")
    suspend fun deleteVisit(id: Long)

    @Query("SELECT * FROM tracking_log ORDER BY receivedAt DESC, id DESC")
    fun observeLog(): Flow<List<TrackingLogEntry>>

    @Query("SELECT * FROM tracking_log ORDER BY receivedAt DESC, id DESC")
    suspend fun log(): List<TrackingLogEntry>

    @Insert
    suspend fun addLog(entry: TrackingLogEntry)

    @Query("DELETE FROM tracking_log WHERE receivedAt < :before")
    suspend fun deleteLogBefore(before: Instant)
}
