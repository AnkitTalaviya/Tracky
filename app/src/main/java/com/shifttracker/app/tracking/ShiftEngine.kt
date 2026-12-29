package com.shifttracker.app.tracking

import androidx.room3.withWriteTransaction
import com.shifttracker.app.data.AppDatabase
import com.shifttracker.app.domain.Decision
import com.shifttracker.app.domain.EndChoice
import com.shifttracker.app.domain.GeofenceRules
import com.shifttracker.app.domain.ScheduleCalendar
import com.shifttracker.app.domain.ShiftEdit
import com.shifttracker.app.domain.StayRules
import com.shifttracker.app.domain.TrackingSnapshot
import com.shifttracker.app.domain.coversEventsUntil
import com.shifttracker.app.model.ArrivalReason
import com.shifttracker.app.model.ChangeKind
import com.shifttracker.app.model.DepartureAction
import com.shifttracker.app.model.EventOutcome
import com.shifttracker.app.model.GeofenceEvent
import com.shifttracker.app.model.LogKind
import com.shifttracker.app.model.PendingEnd
import com.shifttracker.app.model.PendingEndStage
import com.shifttracker.app.model.Presence
import com.shifttracker.app.model.Shift
import com.shifttracker.app.model.ShiftChange
import com.shifttracker.app.model.ShiftTime
import com.shifttracker.app.model.TimeSource
import com.shifttracker.app.model.TrackingLogEntry
import com.shifttracker.app.model.TrackingSettings
import com.shifttracker.app.model.Transition
import com.shifttracker.app.model.UnansweredVisit
import com.shifttracker.app.model.WaitingArrival
import com.shifttracker.app.model.Workplace
import com.shifttracker.app.model.WorkplaceMonitoring
import com.shifttracker.app.model.without
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** Tells the user what happened to a shift, or asks about it. */
interface ShiftNotifier {
    fun shiftStarted(shift: Shift)

    fun shiftEnded(shift: Shift)

    /** A late report showed the user was back in time, so an ended shift is running again. */
    fun shiftResumed(shift: Shift)

    /** @param end the time to offer, usually the nearest full hour. */
    fun askWhetherShiftEnded(shift: Shift, pendingEnd: PendingEnd, end: Instant)

    /** @param start the time to offer, usually the nearest full hour. */
    fun suggestStart(workplace: Workplace, arrival: WaitingArrival, start: Instant)

    /** The user has left again after a long stay without having started a shift. */
    fun askAboutVisit(workplace: Workplace, visit: UnansweredVisit, start: Instant, end: Instant)

    fun otherShiftRunning(workplace: Workplace, arrival: WaitingArrival, running: Shift)

    fun askIfStillWorking(shift: Shift)

    fun clearShift(shiftId: Long)

    fun clearArrival(workplaceId: Long)

    fun clearVisit(visitId: Long)
}

/** Wakes the app once at the given time, even if it is closed. Null cancels. */
fun interface WakeUpAlarm {
    fun set(at: Instant?)
}

/**
 * The only place where shifts change.
 *
 * Buttons, notifications, alarms and geofence events all end up here. Each operation takes a lock and
 * runs in one database transaction, so two events arriving together cannot both start a shift, and a
 * process killed halfway leaves nothing half-done. Notifications and the alarm follow the commit.
 */
class ShiftEngine(
    private val database: AppDatabase,
    private val currentSettings: suspend () -> TrackingSettings,
    private val notifier: ShiftNotifier,
    private val alarm: WakeUpAlarm,
    private val clock: Clock = Clock.systemUTC(),
    private val currentZone: () -> ZoneId = ZoneId::systemDefault,
) {
    private val workplaces = database.workplaces()
    private val schedules = database.schedules()
    private val shifts = database.shifts()
    private val tracking = database.tracking()
    private val lock = Mutex()

    // ---- Clocking in and out by hand ----

    /** Starts a shift now. Returns null if one is already running. */
    suspend fun clockIn(workplaceId: Long?): Shift? = change {
        if (shifts.active() != null) return@change null
        val workplace = workplaceId?.let { workplaces.get(it) }
        start(workplace, ShiftTime.manual(now))
    }

    /** Ends the running shift now. Returns null if there is none. */
    suspend fun clockOut(): Shift? = change {
        val running = shifts.active() ?: return@change null
        val ended = finish(running, ShiftTime.manual(maxOf(now, running.start.at)))
        // Walking out past the geofence edge must not start the shift all over again.
        pauseAutoStart(running.workplaceId, now.plus(maxOf(settings.gracePeriod, MIN_PAUSE)))
        announce { clearShift(running.id) }
        releaseHeldArrivals(ended.end)
        ended
    }

    // ---- Automatic tracking ----

    /** Handles geofence reports. Safe to call with repeated, late or unordered events. */
    suspend fun onGeofenceEvents(events: List<GeofenceEvent>): Unit = change {
        events.sortedBy { it.detectedAt }.forEach { handle(it) }
        settleIfDue()
        settleStays()
    }

    /** Does whatever has become due: a grace period, a minimum stay, or the reminder. */
    suspend fun processDue(): Unit = change {
        settleIfDue()
        settleStays()
        remindIfOverdue()
    }

    /**
     * After a restart, alarms and notifications are gone. If a grace period ran out while the phone
     * was off, waits a little longer so the first location report can still show a return.
     */
    suspend fun onDeviceRestarted(): Unit = change {
        repeatStayQuestions()
        val pending = tracking.pendingEnd() ?: return@change
        when (pending.stage) {
            PendingEndStage.GRACE_PERIOD -> {
                val earliest = now.plus(RESTART_MARGIN)
                if (pending.actAt < earliest) {
                    tracking.savePendingEnd(pending.copy(actAt = earliest))
                }
            }

            PendingEndStage.WAITING_FOR_ANSWER -> {
                val shift = shifts.get(pending.shiftId) ?: return@change
                val end = offeredEnd(shift, pending)
                announce { askWhetherShiftEnded(shift, pending, end) }
            }
        }
    }

    /**
     * Automation no longer covers these workplaces, so nothing automatic may still happen for them.
     * A running shift keeps running until the user ends it.
     */
    suspend fun stopWatching(workplaceIds: Collection<Long>): Unit = change {
        val pending = tracking.pendingEnd()
        if (pending != null && pending.workplaceId in workplaceIds) {
            tracking.clearPendingEnd()
            announce { clearShift(pending.shiftId) }
        }
        for (id in workplaceIds) {
            dropArrival(id)
            val known = tracking.monitoring(id) ?: continue
            tracking.saveMonitoring(
                known.copy(
                    presence = Presence.UNKNOWN,
                    awaitingFirstReport = true,
                    autoStartPausedUntil = null,
                ),
            )
        }
    }

    // ---- Answers to questions and undo ----

    /** Ends the shift when the phone left, at the [offered] time the user saw on the button. */
    suspend fun confirmEnd(shiftId: Long, offered: Instant? = null): Shift? = change {
        val shift = shifts.active()?.takeIf { it.id == shiftId } ?: return@change null
        val pending = tracking.pendingEnd() ?: return@change null
        val at = offered?.takeIf { it > shift.start.at && it <= now } ?: offeredEnd(shift, pending)
        endAsConfirmed(shift, pending.asShiftTime().copy(at = at, needsReview = false))
    }

    /** Ends the shift at a time the user picked. Null if it is not possible any more. */
    suspend fun endAt(shiftId: Long, time: Instant): Shift? = change {
        val shift = shifts.active()?.takeIf { it.id == shiftId } ?: return@change null
        if (time <= shift.start.at || time > now) return@change null
        val end = tracking.pendingEnd()?.asShiftTime()?.editedTo(time) ?: ShiftTime.manual(time)
        endAsConfirmed(shift, end)
    }

    /** The user is still working, so the pending end or the reminder is dropped. */
    suspend fun keepWorking(shiftId: Long): Unit = change {
        val shift = shifts.active()?.takeIf { it.id == shiftId } ?: return@change
        tracking.clearPendingEnd()
        dropAllArrivals()
        shifts.update(shift.copy(longShiftReminderSent = now >= shift.overdueAt))
        announce { clearShift(shiftId) }
    }

    /** Removes a shift that was started by mistake. */
    suspend fun undoStart(shiftId: Long): Boolean = change {
        val shift = shifts.active()?.takeIf { it.id == shiftId } ?: return@change false
        shifts.delete(shiftId)
        // Do not start it again when the location flickers at the edge of the geofence.
        val quietUntil = maxOf(shift.scheduledEnd ?: now, now.plus(MIN_PAUSE))
        pauseAutoStart(shift.workplaceId, quietUntil)
        announce { clearShift(shiftId) }
        true
    }

    /** Lets an ended shift run on. Fails if another shift has started in the meantime. */
    suspend fun undoEnd(shiftId: Long): Boolean = change {
        val shift = shifts.get(shiftId) ?: return@change false
        if (shift.isActive || shifts.active() != null) return@change false
        reopen(shift)
        announce { clearShift(shiftId) }
        true
    }

    /** Starts a shift for an arrival, at the [offered] time the user saw on the button. */
    suspend fun startFromArrival(workplaceId: Long, offered: Instant? = null): Shift? = change {
        if (shifts.active() != null) return@change null
        val arrival = tracking.arrival(workplaceId) ?: return@change null
        val workplace = workplaces.get(workplaceId) ?: return@change null
        val at = offered?.takeIf { it <= now } ?: offeredStart(arrival)
        start(workplace, arrival.asShiftTime().copy(at = at))
    }

    /** Starts a shift for an arrival at a time the user picked. */
    suspend fun startFromArrivalAt(workplaceId: Long, time: Instant): Shift? = change {
        if (shifts.active() != null || time > now) return@change null
        val arrival = tracking.arrival(workplaceId) ?: return@change null
        val workplace = workplaces.get(workplaceId) ?: return@change null
        start(workplace, arrival.asShiftTime().editedTo(time))
    }

    /** The visit was work. Without times from the user, the offered ones are saved. */
    suspend fun recordVisit(visitId: Long, times: Pair<Instant, Instant>? = null): Shift? = change {
        val visit = tracking.visits().firstOrNull { it.id == visitId } ?: return@change null
        val workplace = workplaces.get(visit.workplaceId) ?: return@change null
        val offered = StayRules.timesFor(visit, settings, zone, now)
        val (startAt, endAt) = times ?: offered
        if (startAt >= endAt || endAt > now) return@change null
        val shift = insert(
            Shift(
                workplaceId = workplace.id,
                workplaceName = workplace.name,
                zone = zone,
                start = visit.arrival().asShiftTime().confirmedAt(startAt, isOffered = times == null),
                end = ShiftTime(
                    at = visit.leftAt,
                    source = TimeSource.AUTOMATIC,
                    detectedAt = visit.leftAt,
                    receivedAt = visit.departureReceivedAt,
                ).confirmedAt(endAt, isOffered = times == null),
                activeSlot = null,
                scheduledEnd = scheduledEnd(workplace, startAt),
            ),
        )
        dropVisit(visitId)
        shift
    }

    /** The user was there for something else. */
    suspend fun dismissVisit(visitId: Long): Unit = change { dropVisit(visitId) }

    /** Ends the running shift and starts one at the workplace where the phone arrived. */
    suspend fun switchToArrival(workplaceId: Long): Shift? = change {
        val arrival = tracking.arrival(workplaceId) ?: return@change null
        val workplace = workplaces.get(workplaceId) ?: return@change null
        val running = shifts.active() ?: return@change start(workplace, arrival.asShiftTime())
        // Without a recorded departure, arriving elsewhere is the latest the old shift can have ended.
        val end = tracking.pendingEnd()?.asShiftTime()
            ?: arrival.asShiftTime().copy(needsReview = true)
        if (end.at <= running.start.at || end.at > arrival.arrivedAt) return@change null
        finish(running, end)
        announce { clearShift(running.id) }
        start(workplace, arrival.asShiftTime())
    }

    suspend fun dismissArrival(workplaceId: Long): Unit = change { dropArrival(workplaceId) }

    // ---- Editing ----

    suspend fun addShift(edit: ShiftEdit): Shift = change {
        val workplace = edit.workplaceId?.let { workplaces.get(it) }
        insert(
            Shift(
                workplaceId = workplace?.id,
                workplaceName = workplace?.name,
                zone = zone,
                start = ShiftTime.manual(edit.start),
                end = (edit.end as? EndChoice.At)?.let { ShiftTime.manual(it.time) },
                activeSlot = null,
                notes = edit.notes.trim(),
                breakMinutes = edit.breakMinutes,
                extraPercent = edit.extraPercent,
                extraAmount = edit.extraAmount,
            ),
        )
    }

    /** Saves the user's corrections and notes what changed. Saving also counts as having checked. */
    suspend fun updateShift(shiftId: Long, edit: ShiftEdit): Shift? = change {
        val old = shifts.get(shiftId) ?: return@change null
        val workplace = edit.workplaceId?.let { workplaces.get(it) }
        val sameWorkplace = edit.workplaceId == old.workplaceId
        val pending = tracking.pendingEnd()?.takeIf { it.shiftId == shiftId }
        val keepsRunning = old.isActive && edit.end == EndChoice.StillRunning

        val end = when (val choice = edit.end) {
            is EndChoice.At ->
                (old.end ?: pending?.asShiftTime() ?: ShiftTime.manual(choice.time))
                    .editedTo(choice.time)

            // The shift may have ended while the editor was open. That end must not get lost,
            // unless it contradicts the new start.
            EndChoice.StillRunning -> old.end?.takeIf { it.at > edit.start }
            EndChoice.Unknown -> null
        }
        val updated = old.copy(
            workplaceId = if (sameWorkplace) old.workplaceId else workplace?.id,
            workplaceName = if (sameWorkplace) old.workplaceName else workplace?.name,
            start = old.start.editedTo(edit.start),
            end = end,
            activeSlot = if (keepsRunning) Shift.ACTIVE else null,
            scheduledEnd =
                if (keepsRunning) workplace?.let { scheduledEnd(it, edit.start) }
                else old.scheduledEnd,
            returnDeadline = null,
            notes = edit.notes.trim(),
            // A rate kept from before a raise belongs to the workplace where the shift was.
            hourlyRate = old.hourlyRate.takeIf { sameWorkplace && !edit.useCurrentRate },
            payRules = old.payRules.takeIf { !edit.useCurrentRate },
            breakMinutes = edit.breakMinutes,
            extraPercent = edit.extraPercent,
            extraAmount = edit.extraAmount,
        )
        shifts.update(updated)
        recordDifferences(old, updated)

        if (keepsRunning) {
            val outdated = pending != null &&
                (pending.leftAt <= updated.start.at || pending.workplaceId != updated.workplaceId)
            if (outdated) tracking.clearPendingEnd()
        } else {
            if (pending != null) tracking.clearPendingEnd()
            announce { clearShift(shiftId) }
            if (old.isActive) releaseHeldArrivals(updated.end)
        }
        updated
    }

    /** The user looked at the doubtful times and they are right. */
    suspend fun confirmTimes(shiftId: Long): Unit = change {
        val shift = shifts.get(shiftId) ?: return@change
        shifts.update(
            shift.copy(
                start = shift.start.copy(needsReview = false),
                end = shift.end?.copy(needsReview = false),
            ),
        )
        record(shiftId, ChangeKind.CONFIRMED)
    }

    suspend fun deleteShift(shiftId: Long): Unit = change {
        val shift = shifts.get(shiftId) ?: return@change
        shifts.delete(shiftId)
        announce { clearShift(shiftId) }
        if (shift.isActive) {
            pauseAutoStart(shift.workplaceId, maxOf(shift.scheduledEnd ?: now, now.plus(MIN_PAUSE)))
            releaseHeldArrivals(ended = null)
        }
    }

    /** Deletes every record. The lock keeps an event from being written back halfway through. */
    suspend fun eraseAll(): Unit = lock.withLock {
        withContext(NonCancellable) {
            database.clearAllTables()
            alarm.set(null)
        }
    }

    // ---- Internals ----

    private suspend fun <T> change(block: suspend Change.() -> T): T = lock.withLock {
        // Once started, finish even if the screen that asked for it is closed.
        withContext(NonCancellable) {
            val change = Change(
                now = clock.instant().truncatedTo(ChronoUnit.MILLIS),
                settings = currentSettings(),
                zone = currentZone(),
            )
            val result = database.withWriteTransaction { change.block() }
            change.announcements.forEach { announcement -> notifier.announcement() }
            alarm.set(nextWakeUp())
            result
        }
    }

    private suspend fun nextWakeUp(): Instant? = listOfNotNull(
        nextShiftWakeUp(),
        tracking.arrivals().mapNotNull { it.askAt }.minOrNull(),
        tracking.visits().mapNotNull { it.askAt }.minOrNull(),
    ).minOrNull()

    private suspend fun nextShiftWakeUp(): Instant? {
        val running = shifts.active() ?: return null
        val pending = tracking.pendingEnd()
        return when {
            pending?.stage == PendingEndStage.GRACE_PERIOD -> pending.actAt
            pending != null || running.longShiftReminderSent -> null
            else -> running.overdueAt
        }
    }

    /** One transaction in progress. */
    private inner class Change(
        val now: Instant,
        val settings: TrackingSettings,
        val zone: ZoneId,
    ) {
        val announcements = mutableListOf<ShiftNotifier.() -> Unit>()

        fun announce(message: ShiftNotifier.() -> Unit) {
            announcements += message
        }

        // -- Shifts --

        suspend fun start(workplace: Workplace?, start: ShiftTime): Shift {
            dropAllArrivals()
            return insert(
                Shift(
                    workplaceId = workplace?.id,
                    workplaceName = workplace?.name,
                    zone = zone,
                    start = start,
                    end = null,
                    activeSlot = Shift.ACTIVE,
                    scheduledEnd = workplace?.let { scheduledEnd(it, start.at) },
                ),
            )
        }

        suspend fun insert(draft: Shift): Shift {
            val shift = draft.copy(id = shifts.insert(draft))
            record(shift.id, ChangeKind.CREATED)
            return shift
        }

        suspend fun finish(
            shift: Shift,
            end: ShiftTime,
            returnDeadline: Instant? = null,
        ): Shift {
            val finished = shift.copy(end = end, activeSlot = null, returnDeadline = returnDeadline)
            shifts.update(finished)
            tracking.clearPendingEnd()
            return finished
        }

        suspend fun endAsConfirmed(shift: Shift, end: ShiftTime): Shift {
            val ended = finish(shift, end)
            record(shift.id, ChangeKind.CONFIRMED)
            announce { clearShift(shift.id) }
            releaseHeldArrivals(ended.end)
            return ended
        }

        fun offeredEnd(shift: Shift, pending: PendingEnd): Instant =
            StayRules.endFor(pending.leftAt, settings, shift.zone, now, shift.start.at)

        suspend fun offeredStart(arrival: WaitingArrival): Instant = StayRules.startFor(
            arrival.arrivedAt, settings, zone, now, shifts.lastFinished()?.end?.at,
        )

        suspend fun reopen(shift: Shift): Shift {
            val running = shift.copy(end = null, activeSlot = Shift.ACTIVE, returnDeadline = null)
            shifts.update(running)
            record(shift.id, ChangeKind.REOPENED, oldValue = shift.end?.at)
            dropAllArrivals()
            return running
        }

        suspend fun scheduledEnd(workplace: Workplace, start: Instant): Instant? =
            ScheduleCalendar.matching(
                schedules.forWorkplace(workplace.id).without(database.daysOff().all()),
                start,
                zone,
                database.plannedShifts().forWorkplace(workplace.id),
            )?.end

        // -- Geofence events --

        suspend fun handle(event: GeofenceEvent) {
            val workplace = workplaces.get(event.workplaceId) ?: return
            if (!settings.automaticTracking || !workplace.enabled) {
                log(event, workplace, EventOutcome.IGNORED_TRACKING_OFF)
                return
            }
            var decision = GeofenceRules.decide(event, snapshot(workplace))
            if (decision == Decision.SettlePendingEnd) {
                tracking.pendingEnd()?.let { settle(it) }
                decision = GeofenceRules.decide(event, snapshot(workplace))
            }
            val outcome = carryOut(decision, event, workplace)
            if (outcome != EventOutcome.IGNORED_OUT_OF_ORDER) {
                if (event.transition == Transition.LEFT) endVisit(event)
                rememberPresence(event)
            }
            log(event, workplace, outcome)
        }

        suspend fun carryOut(
            decision: Decision,
            event: GeofenceEvent,
            workplace: Workplace,
        ): EventOutcome = when (decision) {
            is Decision.Ignore -> decision.outcome

            is Decision.StartShift ->
                beginStay(event.asArrival(ArrivalReason.SCHEDULED, decision.uncertain), workplace)

            is Decision.SuggestStart ->
                beginStay(event.asArrival(decision.reason, decision.uncertain), workplace)

            is Decision.HoldArrival -> {
                val arrival =
                    event.asArrival(ArrivalReason.OTHER_SHIFT_RUNNING, decision.uncertain)
                tracking.saveArrival(arrival)
                val running = shifts.active()
                if (decision.alert && running != null) {
                    announce { otherShiftRunning(workplace, arrival, running) }
                }
                EventOutcome.ARRIVAL_HELD
            }

            Decision.CancelPendingEnd -> {
                tracking.clearPendingEnd()
                EventOutcome.END_CANCELLED
            }

            is Decision.ReopenShift -> {
                val running = reopen(decision.shift)
                announce { shiftResumed(running) }
                EventOutcome.SHIFT_REOPENED
            }

            is Decision.BeginGrace -> {
                tracking.savePendingEnd(decision.pendingEnd)
                EventOutcome.GRACE_STARTED
            }

            // Settling leaves no grace period behind, so the second decision is never this one.
            Decision.SettlePendingEnd -> error("The pending end was settled already")
        }

        suspend fun snapshot(workplace: Workplace): TrackingSnapshot {
            val active = shifts.active()
            return TrackingSnapshot(
                workplace = workplace,
                schedules = schedules.forWorkplace(workplace.id).without(database.daysOff().all()),
                planned = database.plannedShifts().forWorkplace(workplace.id),
                monitoring = tracking.monitoring(workplace.id)
                    ?: WorkplaceMonitoring(workplace.id),
                activeShift = active,
                activeWorkplace = active?.workplaceId?.let { workplaces.get(it) },
                pendingEnd = tracking.pendingEnd(),
                lastFinishedShift = shifts.lastFinished(),
                settings = settings,
                zone = zone,
            )
        }

        suspend fun rememberPresence(event: GeofenceEvent) {
            val known = tracking.monitoring(event.workplaceId)
                ?: WorkplaceMonitoring(event.workplaceId)
            // A last event in the future means the clock was set back. It is no use for ordering.
            val last = known.lastEventAt?.takeIf { it <= event.receivedAt }
            tracking.saveMonitoring(
                known.copy(
                    presence = when (event.transition) {
                        Transition.ARRIVED -> Presence.INSIDE
                        Transition.LEFT -> Presence.OUTSIDE
                    },
                    lastEventAt = if (last == null) event.detectedAt else maxOf(last, event.detectedAt),
                    awaitingFirstReport = false,
                ),
            )
        }

        suspend fun pauseAutoStart(workplaceId: Long?, until: Instant) {
            val id = workplaceId ?: return
            val known = tracking.monitoring(id) ?: return
            tracking.saveMonitoring(known.copy(autoStartPausedUntil = until))
        }

        // -- Pending ends --

        suspend fun settleIfDue() {
            val pending = tracking.pendingEnd() ?: return
            if (pending.stage == PendingEndStage.GRACE_PERIOD && pending.actAt <= now) {
                settle(pending)
            }
        }

        /** The grace period is over: end the shift, or ask if that is what the user wants. */
        suspend fun settle(pending: PendingEnd) {
            val shift = shifts.get(pending.shiftId) ?: return
            val end = offeredEnd(shift, pending)
            val endTime = pending.asShiftTime().copy(at = end)
            val wasAsked = pending.stage == PendingEndStage.WAITING_FOR_ANSWER
            val mayEnd = settings.departureAction == DepartureAction.END_AUTOMATICALLY &&
                pending.departureSeen
            if (wasAsked) {
                // Never answered, and the next working day has begun.
                val ended = finish(shift, endTime.copy(needsReview = true))
                announce { shiftEnded(ended) }
                releaseHeldArrivals(ended.end)
            } else if (mayEnd) {
                val ended = finish(shift, endTime, pending.graceEndsAt)
                announce { shiftEnded(ended) }
                releaseHeldArrivals(ended.end)
            } else {
                val waiting = pending.copy(stage = PendingEndStage.WAITING_FOR_ANSWER)
                tracking.savePendingEnd(waiting)
                announce { askWhetherShiftEnded(shift, waiting, end) }
            }
        }

        suspend fun remindIfOverdue() {
            val running = shifts.active() ?: return
            val alreadyAsking = tracking.pendingEnd() != null || running.longShiftReminderSent
            if (alreadyAsking || now < running.overdueAt) return
            shifts.update(running.copy(longShiftReminderSent = true))
            announce { askIfStillWorking(running) }
        }

        // -- Stays --

        /** The user arrived. Nothing happens until they have stayed long enough to be working. */
        suspend fun beginStay(arrived: WaitingArrival, workplace: Workplace): EventOutcome {
            // Back after a few minutes outside: the stay goes on from the first arrival.
            val continued = tracking.visits().firstOrNull {
                it.workplaceId == workplace.id && it.askAt != null &&
                    arrived.arrivedAt >= it.leftAt &&
                    arrived.arrivedAt <= StayRules.returnDeadline(it, settings)
            }
            if (continued != null) dropVisit(continued.id)
            val arrival = continued?.arrival() ?: arrived
            val askAt = StayRules.askAt(arrival.arrivedAt, settings, zone)
            if (askAt <= now) return concludeStay(arrival, workplace)
            tracking.saveArrival(arrival.copy(askAt = askAt))
            return EventOutcome.ARRIVAL_WAITING
        }

        /** Long enough to be work: start the shift, or ask if that is what the user wants. */
        suspend fun concludeStay(arrival: WaitingArrival, workplace: Workplace): EventOutcome {
            val at = offeredStart(arrival)
            if (arrival.reason == ArrivalReason.SCHEDULED) {
                val shift = start(workplace, arrival.asShiftTime().copy(at = at))
                announce { shiftStarted(shift) }
                return EventOutcome.SHIFT_STARTED
            }
            val asked = arrival.copy(askAt = null)
            tracking.saveArrival(asked)
            announce { suggestStart(workplace, asked, at) }
            return EventOutcome.START_SUGGESTED
        }

        /** The user left before a shift was started. Whether that matters is decided later. */
        suspend fun endVisit(event: GeofenceEvent) {
            val arrival = tracking.arrival(event.workplaceId) ?: return
            dropArrival(event.workplaceId)
            val isStay = arrival.reason != ArrivalReason.OTHER_SHIFT_RUNNING
            if (!isStay || event.detectedAt <= arrival.arrivedAt) return
            val visit = UnansweredVisit(
                workplaceId = event.workplaceId,
                arrivedAt = arrival.arrivedAt,
                arrivalReceivedAt = arrival.receivedAt,
                leftAt = event.detectedAt,
                departureReceivedAt = event.receivedAt,
                reason = arrival.reason,
                uncertain = arrival.uncertain,
                departureSeen = tracking.monitoring(event.workplaceId)?.awaitingFirstReport == false,
                askAt = null,
            )
            val askAt = maxOf(
                StayRules.returnDeadline(visit, settings),
                StayRules.nearest(visit.leftAt, settings.roundingMinutes, zone),
            )
            tracking.saveVisit(visit.copy(askAt = askAt))
        }

        suspend fun settleStays() {
            for (arrival in tracking.arrivals()) {
                if (arrival.askAt == null || arrival.askAt > now) continue
                val workplace = workplaces.get(arrival.workplaceId)
                if (workplace == null || shifts.active() != null) dropArrival(arrival.workplaceId)
                else concludeStay(arrival, workplace)
            }
            for (visit in tracking.visits()) {
                if (visit.arrivedAt < now.minus(VISIT_RETENTION)) {
                    dropVisit(visit.id)
                    continue
                }
                if (visit.askAt == null || visit.askAt > now) continue
                val workplace = workplaces.get(visit.workplaceId)
                val isRecorded = shifts.all().any {
                    it.start.at < visit.leftAt && (it.end?.at ?: now) > visit.arrivedAt
                }
                if (workplace == null || isRecorded || !StayRules.isWorthAsking(visit, settings)) {
                    dropVisit(visit.id)
                } else {
                    val asked = visit.copy(askAt = null)
                    tracking.saveVisit(asked)
                    announceVisit(workplace, asked)
                }
            }
        }

        fun announceVisit(workplace: Workplace, visit: UnansweredVisit) {
            val (start, end) = StayRules.timesFor(visit, settings, zone, now)
            announce { askAboutVisit(workplace, visit, start, end) }
        }

        /** Restarting removed the notifications. What is due waits for the first location report. */
        suspend fun repeatStayQuestions() {
            val earliest = now.plus(RESTART_MARGIN)
            for (arrival in tracking.arrivals()) {
                if (arrival.reason == ArrivalReason.OTHER_SHIFT_RUNNING) continue
                val askAt = maxOf(arrival.askAt ?: earliest, earliest)
                tracking.saveArrival(arrival.copy(askAt = askAt))
            }
            for (visit in tracking.visits()) {
                val workplace = workplaces.get(visit.workplaceId) ?: continue
                if (visit.askAt == null) announceVisit(workplace, visit)
                else tracking.saveVisit(visit.copy(askAt = maxOf(visit.askAt, earliest)))
            }
        }

        suspend fun dropVisit(visitId: Long) {
            tracking.deleteVisit(visitId)
            announce { clearVisit(visitId) }
        }

        // -- Arrivals --

        /**
         * An arrival that found another shift running gets its turn once that shift has ended. It is
         * judged as if it had just come in, so the new shift starts at the real arrival time.
         */
        suspend fun releaseHeldArrivals(ended: ShiftTime?) {
            val endedAt = ended?.coversEventsUntil
            for (arrival in tracking.arrivals()) {
                if (arrival.reason != ArrivalReason.OTHER_SHIFT_RUNNING) continue
                val workplace = workplaces.get(arrival.workplaceId)
                val overlapsEndedShift = endedAt != null && arrival.arrivedAt < endedAt
                if (workplace == null || overlapsEndedShift || shifts.active() != null) {
                    dropArrival(arrival.workplaceId)
                    continue
                }
                val event = GeofenceEvent(
                    workplaceId = arrival.workplaceId,
                    transition = Transition.ARRIVED,
                    detectedAt = arrival.arrivedAt,
                    receivedAt = arrival.receivedAt,
                )
                when (val decision = GeofenceRules.decideStart(event, snapshot(workplace))) {
                    is Decision.StartShift, is Decision.SuggestStart ->
                        carryOut(decision, event, workplace)

                    else -> dropArrival(arrival.workplaceId)
                }
            }
        }

        suspend fun dropArrival(workplaceId: Long) {
            tracking.arrival(workplaceId) ?: return
            tracking.deleteArrival(workplaceId)
            announce { clearArrival(workplaceId) }
        }

        suspend fun dropAllArrivals() {
            tracking.arrivals().forEach { dropArrival(it.workplaceId) }
        }

        // -- History and log --

        suspend fun record(
            shiftId: Long,
            kind: ChangeKind,
            oldValue: Any? = null,
            newValue: Any? = null,
        ) {
            shifts.insertChanges(
                listOf(
                    ShiftChange(
                        shiftId = shiftId,
                        changedAt = now,
                        kind = kind,
                        oldValue = oldValue?.toString(),
                        newValue = newValue?.toString(),
                    ),
                ),
            )
        }

        suspend fun recordDifferences(old: Shift, new: Shift) {
            if (old.start.at != new.start.at) {
                record(old.id, ChangeKind.START, old.start.at, new.start.at)
            }
            if (old.end?.at != new.end?.at || old.isActive != new.isActive) {
                record(old.id, ChangeKind.END, old.end?.at, new.end?.at)
            }
            if (old.workplaceName != new.workplaceName) {
                record(old.id, ChangeKind.WORKPLACE, old.workplaceName, new.workplaceName)
            }
            if (old.notes != new.notes) {
                record(old.id, ChangeKind.NOTES, old.notes, new.notes)
            }
            if (old.hourlyRate != new.hourlyRate || old.payRules != new.payRules) {
                record(old.id, ChangeKind.RATE, old.hourlyRate, new.hourlyRate)
            }
            if (old.breakMinutes != new.breakMinutes) {
                record(old.id, ChangeKind.BREAK, old.breakMinutes, new.breakMinutes)
            }
            if (old.extraPercent != new.extraPercent || old.extraAmount != new.extraAmount) {
                record(old.id, ChangeKind.EXTRA)
            }
        }

        suspend fun log(event: GeofenceEvent, workplace: Workplace, outcome: EventOutcome) {
            tracking.addLog(
                TrackingLogEntry(
                    kind = when (event.transition) {
                        Transition.ARRIVED -> LogKind.ARRIVED
                        Transition.LEFT -> LogKind.LEFT
                    },
                    workplaceName = workplace.name,
                    detectedAt = event.detectedAt,
                    receivedAt = event.receivedAt,
                    outcome = outcome,
                ),
            )
        }
    }

    companion object {
        /** Shortest time an arrival is not trusted after the user stopped a shift by hand. */
        val MIN_PAUSE: Duration = Duration.ofMinutes(15)

        /** How long to wait after a restart before acting on an overdue grace period. */
        val RESTART_MARGIN: Duration = Duration.ofMinutes(5)

        /** Visits nobody answered for are forgotten after this long. */
        val VISIT_RETENTION: Duration = Duration.ofDays(14)
    }
}

private fun GeofenceEvent.asArrival(reason: ArrivalReason, uncertain: Boolean) = WaitingArrival(
    workplaceId = workplaceId,
    arrivedAt = detectedAt,
    receivedAt = receivedAt,
    reason = reason,
    uncertain = uncertain,
)

private fun UnansweredVisit.arrival() = WaitingArrival(
    workplaceId = workplaceId,
    arrivedAt = arrivedAt,
    receivedAt = arrivalReceivedAt,
    reason = reason,
    uncertain = uncertain,
)

/** The user agreed to [time]: a rounded estimate they were offered, or one they typed. */
private fun ShiftTime.confirmedAt(time: Instant, isOffered: Boolean): ShiftTime =
    if (isOffered) copy(at = time, needsReview = false) else editedTo(time)

private fun WaitingArrival.asShiftTime() = ShiftTime(
    at = arrivedAt,
    source = TimeSource.AUTOMATIC,
    detectedAt = arrivedAt,
    receivedAt = receivedAt,
    needsReview = uncertain,
)

private fun PendingEnd.asShiftTime() = ShiftTime(
    at = leftAt,
    source = TimeSource.AUTOMATIC,
    detectedAt = leftAt,
    receivedAt = receivedAt,
    needsReview = !departureSeen ||
        Duration.between(leftAt, receivedAt) > GeofenceEvent.LATE_DELIVERY,
)
