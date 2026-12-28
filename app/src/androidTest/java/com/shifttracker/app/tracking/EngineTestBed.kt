package com.shifttracker.app.tracking

import android.content.Context
import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import com.shifttracker.app.data.AppDatabase
import com.shifttracker.app.model.ArrivalAction
import com.shifttracker.app.model.DepartureAction
import com.shifttracker.app.model.EventOutcome
import com.shifttracker.app.model.GeofenceEvent
import com.shifttracker.app.model.PendingEnd
import com.shifttracker.app.model.Presence
import com.shifttracker.app.model.Schedule
import com.shifttracker.app.model.Shift
import com.shifttracker.app.model.TrackingSettings
import com.shifttracker.app.model.Transition
import com.shifttracker.app.model.UnansweredVisit
import com.shifttracker.app.model.WaitingArrival
import com.shifttracker.app.model.Workplace
import com.shifttracker.app.model.WorkplaceMonitoring
import java.time.Clock
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/**
 * The real engine on a real SQLite database, with a clock that tests can move.
 *
 * All times are local times in Berlin. "Mon 09:02" style helpers keep the tests readable: the week
 * starts on Monday 7 December 2026.
 */
class EngineTestBed {
    val zone: ZoneId = ZoneId.of("Europe/Berlin")

    /** Everything at once and to the minute, so that tests see one rule at a time. */
    var settings = TrackingSettings(
        automaticTracking = true,
        arrivalAction = ArrivalAction.START_AUTOMATICALLY,
        departureAction = DepartureAction.END_AUTOMATICALLY,
        stayMinutes = 0,
        roundingMinutes = 0,
    )

    /** The clock time on the button of the latest question. */
    var offered: Instant? = null
    val notices = mutableListOf<String>()
    var wakeUpAt: Instant? = null

    private var now: Instant = time("Mon 06:00")
    private val clock = object : Clock() {
        override fun getZone(): ZoneId = this@EngineTestBed.zone
        override fun withZone(zone: ZoneId): Clock = this
        override fun instant(): Instant = now
    }

    val database: AppDatabase = Room.inMemoryDatabaseBuilder<AppDatabase>(
        ApplicationProvider.getApplicationContext<Context>(),
    ).setDriver(AndroidSQLiteDriver()).build()

    val engine = ShiftEngine(
        database = database,
        currentSettings = { settings },
        notifier = RecordingNotifier(),
        alarm = { wakeUpAt = it },
        clock = clock,
        currentZone = { zone },
    )

    /** "Mon 09:02" to "Sun 23:59", or "Mon+1 09:02" for the week after. */
    fun time(text: String): Instant {
        val (dayText, clockText) = text.split(" ")
        val nextWeek = dayText.endsWith("+1")
        val day = DayOfWeek.entries.first { it.name.startsWith(dayText.take(3).uppercase()) }
        val date = LocalDateTime.parse("2026-12-07T00:00").toLocalDate()
            .plusDays(day.ordinal.toLong() + if (nextWeek) 7 else 0)
        return date.atTime(LocalTime.parse(clockText)).atZone(zone).toInstant()
    }

    fun setNow(text: String) {
        now = time(text)
    }

    /** Moves the clock and lets a due alarm go off, like AlarmManager would. */
    suspend fun advanceTo(text: String) {
        val target = time(text)
        val alarmAt = wakeUpAt
        if (alarmAt != null && alarmAt <= target) {
            now = maxOf(now, alarmAt)
            engine.processDue()
        }
        now = target
    }

    suspend fun addWorkplace(
        name: String = "Office",
        latitude: Double = 52.52,
        longitude: Double = 13.40,
        presence: Presence = Presence.OUTSIDE,
        awaitingFirstReport: Boolean = false,
    ): Long {
        val id = database.workplaces().insert(
            Workplace(name = name, latitude = latitude, longitude = longitude),
        )
        database.tracking().saveMonitoring(
            WorkplaceMonitoring(
                workplaceId = id,
                presence = presence,
                awaitingFirstReport = awaitingFirstReport,
                registeredSignature = "registered",
            ),
        )
        return id
    }

    suspend fun addSchedule(
        workplaceId: Long,
        start: String = "09:00",
        end: String = "17:00",
        days: Set<DayOfWeek> = DayOfWeek.entries.toSet() - DayOfWeek.SATURDAY - DayOfWeek.SUNDAY,
        windowAfterMinutes: Int? = null,
    ): Long = database.schedules().insert(
        Schedule(
            workplaceId = workplaceId,
            days = days,
            startTime = LocalTime.parse(start),
            endTime = LocalTime.parse(end),
            windowAfterMinutes = windowAfterMinutes,
        ),
    )

    /** Android reports a crossing detected at [detected] and delivered at [received]. */
    suspend fun report(
        transition: Transition,
        workplaceId: Long,
        detected: String,
        received: String = detected,
    ): EventOutcome? {
        advanceTo(received)
        engine.onGeofenceEvents(
            listOf(GeofenceEvent(workplaceId, transition, time(detected), time(received))),
        )
        // By ID, because some tests turn the clock back.
        return database.tracking().log().maxByOrNull { it.id }?.outcome
    }

    suspend fun arrive(workplaceId: Long, detected: String, received: String = detected) =
        report(Transition.ARRIVED, workplaceId, detected, received)

    suspend fun leave(workplaceId: Long, detected: String, received: String = detected) =
        report(Transition.LEFT, workplaceId, detected, received)

    /** The phone restarted or tracking was re-registered, so the next report is only a status. */
    suspend fun registerAgain(workplaceId: Long) {
        val known = checkNotNull(database.tracking().monitoring(workplaceId))
        database.tracking().saveMonitoring(known.copy(awaitingFirstReport = true))
    }

    suspend fun active(): Shift? = database.shifts().active()

    /** Oldest first. */
    suspend fun shifts(): List<Shift> = database.shifts().all().reversed()

    suspend fun pendingEnd(): PendingEnd? = database.tracking().pendingEnd()

    fun close() = database.close()

    private inner class RecordingNotifier : ShiftNotifier {
        override fun shiftStarted(shift: Shift) = add("started ${shift.workplaceName}")
        override fun shiftEnded(shift: Shift) = add("ended ${shift.workplaceName}")
        override fun shiftResumed(shift: Shift) = add("resumed ${shift.workplaceName}")
        override fun askWhetherShiftEnded(shift: Shift, pendingEnd: PendingEnd, end: Instant) {
            offered = end
            add("ended? ${shift.workplaceName}")
        }

        override fun suggestStart(workplace: Workplace, arrival: WaitingArrival, start: Instant) {
            offered = start
            add("start? ${workplace.name} ${arrival.reason}")
        }

        override fun askAboutVisit(
            workplace: Workplace,
            visit: UnansweredVisit,
            start: Instant,
            end: Instant,
        ) = add("worked? ${workplace.name}")

        override fun otherShiftRunning(
            workplace: Workplace,
            arrival: WaitingArrival,
            running: Shift,
        ) = add("switch? ${running.workplaceName} to ${workplace.name}")

        override fun askIfStillWorking(shift: Shift) = add("still working? ${shift.workplaceName}")

        // Clearing is housekeeping. Only messages the user would see are recorded.
        override fun clearShift(shiftId: Long) = Unit
        override fun clearArrival(workplaceId: Long) = Unit
        override fun clearVisit(visitId: Long) = Unit

        private fun add(text: String) {
            notices += text
        }
    }
}
