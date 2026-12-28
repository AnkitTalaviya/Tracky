package com.shifttracker.app.domain

import com.shifttracker.app.model.ArrivalAction
import com.shifttracker.app.model.ArrivalReason
import com.shifttracker.app.model.EventOutcome
import com.shifttracker.app.model.GeofenceEvent
import com.shifttracker.app.model.PendingEnd
import com.shifttracker.app.model.PendingEndStage
import com.shifttracker.app.model.PlannedShift
import com.shifttracker.app.model.Presence
import com.shifttracker.app.model.Schedule
import com.shifttracker.app.model.Shift
import com.shifttracker.app.model.TrackingSettings
import com.shifttracker.app.model.Transition
import com.shifttracker.app.model.Workplace
import com.shifttracker.app.model.WorkplaceMonitoring
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

/** Everything the rules look at when an event comes in. */
data class TrackingSnapshot(
    /** The workplace the event is about, with its schedules and monitoring state. */
    val workplace: Workplace,
    val schedules: List<Schedule>,
    val planned: List<PlannedShift>,
    val monitoring: WorkplaceMonitoring,
    val activeShift: Shift?,
    /** Workplace of [activeShift], if it still exists. */
    val activeWorkplace: Workplace?,
    val pendingEnd: PendingEnd?,
    /** The finished shift with the latest end. */
    val lastFinishedShift: Shift?,
    val settings: TrackingSettings,
    val zone: ZoneId,
)

/** What to do about an event. Decided by [GeofenceRules], carried out by the shift engine. */
sealed interface Decision {
    data class Ignore(val outcome: EventOutcome) : Decision

    data class StartShift(val uncertain: Boolean, val scheduledEnd: Instant) : Decision

    data class SuggestStart(val reason: ArrivalReason, val uncertain: Boolean) : Decision

    /** Another shift is running. Remember the arrival, and tell the user if [alert] is set. */
    data class HoldArrival(val alert: Boolean, val uncertain: Boolean) : Decision

    data object CancelPendingEnd : Decision

    /** The shift is as good as over. Settle its end first, then decide again. */
    data object SettlePendingEnd : Decision

    data class ReopenShift(val shift: Shift) : Decision

    data class BeginGrace(val pendingEnd: PendingEnd) : Decision
}

/**
 * Decides what a geofence event means.
 *
 * Android may deliver events late, twice, or in the wrong order, and it reports the current state
 * whenever a geofence is registered. These rules are pure functions so that each of those cases can
 * be tested without a phone.
 */
object GeofenceRules {

    /** Two equal reports this close together are one crossing reported twice. */
    val REPEAT_WINDOW: Duration = Duration.ofMinutes(2)

    /** Extra wait when a departure is reported after its grace period, so a return can catch up. */
    val LATE_DEPARTURE_MARGIN: Duration = Duration.ofMinutes(2)

    /**
     * Coming back this long after leaving is a new working day, not a break. An end the user never
     * confirmed is then saved and marked for checking, so that it does not swallow the next shift.
     */
    val UNANSWERED_END_LIMIT: Duration = Duration.ofHours(4)

    fun decide(event: GeofenceEvent, snapshot: TrackingSnapshot): Decision {
        // Checked first: right after registering, Android may confirm a known state with an old fix.
        if (isRepeated(event, snapshot.monitoring)) {
            return Decision.Ignore(EventOutcome.IGNORED_REPEATED)
        }
        if (isOutOfOrder(event, snapshot.monitoring)) {
            return Decision.Ignore(EventOutcome.IGNORED_OUT_OF_ORDER)
        }
        return when (event.transition) {
            Transition.ARRIVED -> decideArrival(event, snapshot)
            Transition.LEFT -> decideDeparture(event, snapshot)
        }
    }

    /** Whether an arrival starts a shift, given that none is running. */
    fun decideStart(event: GeofenceEvent, snapshot: TrackingSnapshot): Decision {
        val last = snapshot.lastFinishedShift
        val lastEnd = last?.end?.coversEventsUntil
        if (last != null && lastEnd != null) {
            val backInTime = last.returnDeadline?.let { event.detectedAt in lastEnd..it } ?: false
            if (backInTime && last.workplaceId == event.workplaceId) {
                return Decision.ReopenShift(last)
            }
            if (lastEnd > event.detectedAt) {
                return Decision.Ignore(EventOutcome.IGNORED_ALREADY_RECORDED)
            }
        }

        val monitoring = snapshot.monitoring
        val uncertain = monitoring.awaitingFirstReport || event.deliveredLate
        val occurrence =
            ScheduleCalendar.matching(snapshot.schedules, event.detectedAt, snapshot.zone, snapshot.planned)
        val paused = monitoring.autoStartPausedUntil?.let { event.detectedAt < it } ?: false
        return when {
            snapshot.settings.arrivalAction == ArrivalAction.ASK ->
                Decision.SuggestStart(ArrivalReason.ASK_FIRST, uncertain)

            occurrence == null ->
                Decision.SuggestStart(ArrivalReason.NO_SCHEDULE, uncertain)

            paused ->
                Decision.SuggestStart(ArrivalReason.RECENTLY_STOPPED, uncertain)

            else -> Decision.StartShift(uncertain, scheduledEnd = occurrence.end)
        }
    }

    private fun decideArrival(event: GeofenceEvent, snapshot: TrackingSnapshot): Decision {
        val active = snapshot.activeShift ?: return decideStart(event, snapshot)
        // Clocked in by hand without naming a workplace. Assume it is this one.
        if (active.workplaceId == null) {
            return Decision.Ignore(EventOutcome.IGNORED_ALREADY_ON_SHIFT)
        }

        val pending = snapshot.pendingEnd
        val inGrace = pending?.stage == PendingEndStage.GRACE_PERIOD
        val leftLongAgo = pending != null && pending.departureSeen &&
            event.detectedAt > pending.leftAt.plus(UNANSWERED_END_LIMIT)
        if (leftLongAgo && !inGrace) return Decision.SettlePendingEnd
        val uncertain = snapshot.monitoring.awaitingFirstReport || event.deliveredLate

        if (active.workplaceId == event.workplaceId) {
            return when {
                pending != null && inGrace ->
                    if (event.detectedAt <= pending.graceEndsAt) Decision.CancelPendingEnd
                    else Decision.SettlePendingEnd

                // The user still has to say whether the earlier shift ended. If it did, this
                // arrival starts the next one.
                pending != null -> Decision.HoldArrival(alert = false, uncertain = uncertain)

                // The departure was missed, probably yesterday's.
                event.detectedAt >= active.overdueAt ->
                    Decision.HoldArrival(alert = true, uncertain = uncertain)

                else -> Decision.Ignore(EventOutcome.IGNORED_ALREADY_ON_SHIFT)
            }
        }

        val scheduledHere =
            ScheduleCalendar.matching(snapshot.schedules, event.detectedAt, snapshot.zone, snapshot.planned) != null
        // Starting work somewhere else means the user is not coming back within the grace period.
        if (inGrace && scheduledHere) return Decision.SettlePendingEnd

        val atBothPlaces = snapshot.activeWorkplace?.overlaps(snapshot.workplace) ?: false
        return Decision.HoldArrival(
            alert = scheduledHere && pending == null && !atBothPlaces,
            uncertain = uncertain,
        )
    }

    private fun decideDeparture(event: GeofenceEvent, snapshot: TrackingSnapshot): Decision {
        val active = snapshot.activeShift
            ?: return Decision.Ignore(EventOutcome.IGNORED_NO_ACTIVE_SHIFT)
        if (active.workplaceId != event.workplaceId) {
            return Decision.Ignore(EventOutcome.IGNORED_OTHER_WORKPLACE)
        }
        if (event.detectedAt <= active.start.at) {
            return Decision.Ignore(EventOutcome.IGNORED_BEFORE_SHIFT)
        }

        // The first report after registering only says "you are outside now".
        val departureSeen = !snapshot.monitoring.awaitingFirstReport
        if (!departureSeen && snapshot.monitoring.presence != Presence.INSIDE) {
            // Never seen here, so the user clocked in from somewhere else. Leave the shift alone.
            return Decision.Ignore(EventOutcome.IGNORED_NOT_SEEN_HERE)
        }

        val grace = snapshot.settings.gracePeriod
        val graceEndsAt = (if (departureSeen) event.detectedAt else event.receivedAt).plus(grace)
        val actAt = when {
            grace.isZero -> event.receivedAt
            // Leaving at 17:35 offers 18:00, which must not be in the future when asking.
            graceEndsAt > event.receivedAt -> maxOf(
                graceEndsAt,
                StayRules.nearest(event.detectedAt, snapshot.settings.roundingMinutes, active.zone),
            )

            else -> event.receivedAt.plus(LATE_DEPARTURE_MARGIN)
        }
        return Decision.BeginGrace(
            PendingEnd(
                shiftId = active.id,
                workplaceId = event.workplaceId,
                leftAt = event.detectedAt,
                receivedAt = event.receivedAt,
                graceEndsAt = graceEndsAt,
                actAt = actAt,
                departureSeen = departureSeen,
            ),
        )
    }

    private fun isOutOfOrder(event: GeofenceEvent, monitoring: WorkplaceMonitoring): Boolean {
        val last = monitoring.lastEventAt ?: return false
        // If the last event lies in the future, the phone's clock was set back. Ignoring every event
        // until the clock catches up would silently stop tracking, so carry on instead.
        val clockWasSetBack = last > event.receivedAt
        return event.detectedAt < last && !clockWasSetBack
    }

    private fun isRepeated(event: GeofenceEvent, monitoring: WorkplaceMonitoring): Boolean {
        val alreadyKnown = when (event.transition) {
            Transition.ARRIVED -> monitoring.presence == Presence.INSIDE
            Transition.LEFT -> monitoring.presence == Presence.OUTSIDE
        }
        if (!alreadyKnown) return false
        // A fresh registration confirming what we knew. Nothing happened.
        if (monitoring.awaitingFirstReport) return true
        // Much later than the last one, it is a real crossing whose counterpart got lost.
        val last = monitoring.lastEventAt ?: return false
        return Duration.between(last, event.detectedAt).abs() < REPEAT_WINDOW
    }
}
