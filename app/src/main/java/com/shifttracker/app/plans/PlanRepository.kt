package com.shifttracker.app.plans

import androidx.room3.withWriteTransaction
import com.shifttracker.app.data.AppDatabase
import com.shifttracker.app.domain.Plans
import com.shifttracker.app.domain.ScheduleCalendar
import com.shifttracker.app.model.PlannedShift
import com.shifttracker.app.model.ReminderKind
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

/** Wakes the app for the next reminder, even if it is closed. */
interface ReminderAlarm {
    fun set(at: Instant, kind: ReminderKind)

    fun cancel()
}

interface ReminderNotifier {
    fun remind(planned: PlannedShift, workplaceName: String?)

    fun clearReminder(plannedId: Long)
}

/**
 * Saves planned shifts and sees to their reminders.
 *
 * Android keeps only one alarm for the app: the next reminder due. Each time something changes, or
 * Android has forgotten the alarm, [syncReminders] works out again what is due and what comes next.
 */
class PlanRepository(
    private val database: AppDatabase,
    private val alarm: ReminderAlarm,
    private val notifier: ReminderNotifier,
    private val clock: Clock = Clock.systemUTC(),
    private val currentZone: () -> ZoneId = ZoneId::systemDefault,
) {
    private val plans = database.plannedShifts()
    private val lock = Mutex()

    val all: Flow<List<PlannedShift>> = plans.observeAll()

    suspend fun get(id: Long): PlannedShift? = plans.get(id)

    suspend fun save(planned: PlannedShift): Long {
        val prepared = prepared(planned)
        val id = if (planned.id == 0L) {
            plans.insert(prepared)
        } else {
            plans.update(prepared)
            notifier.clearReminder(planned.id)
            planned.id
        }
        syncReminders()
        return id
    }

    /** Adds all of [shifts] or, if something goes wrong, none. */
    suspend fun addAll(shifts: List<PlannedShift>) {
        database.withWriteTransaction { shifts.forEach { plans.insert(prepared(it)) } }
        syncReminders()
    }

    /** Saving a plan whose reminder time has passed must not set it off on the spot. */
    private fun prepared(planned: PlannedShift): PlannedShift {
        val now = clock.instant()
        val hasPassed = Plans.reminderAt(planned, currentZone())?.let { it <= now } ?: false
        return planned.copy(reminderHandledAt = if (hasPassed) now else null)
    }

    suspend fun delete(id: Long) {
        plans.delete(id)
        notifier.clearReminder(id)
        syncReminders()
    }

    /** Shows reminders that are due and sets the alarm for the next one. Safe to call at any time. */
    suspend fun syncReminders(): Unit = lock.withLock {
        withContext(NonCancellable) {
            val now = clock.instant()
            val zone = currentZone()
            val waiting = plans.all().mapNotNull { planned ->
                if (planned.reminderHandledAt != null) return@mapNotNull null
                Plans.reminderAt(planned, zone)?.let { planned to it }
            }
            val (due, later) = waiting.partition { (_, at) -> at <= now }
            for ((planned, _) in due) {
                plans.markReminderHandled(planned.id, now)
                // Late, for example because the phone was off, is still useful. After the shift it is not.
                if (ScheduleCalendar.occurrence(planned, zone).end > now) {
                    val name = planned.workplaceId?.let { database.workplaces().get(it) }?.name
                    notifier.remind(planned, name)
                }
            }
            val next = later.minByOrNull { (_, at) -> at }
            if (next == null) alarm.cancel() else alarm.set(next.second, next.first.reminderKind)
        }
    }
}
