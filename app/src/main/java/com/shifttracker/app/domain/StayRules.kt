package com.shifttracker.app.domain

import com.shifttracker.app.model.ShiftTime
import com.shifttracker.app.model.TrackingSettings
import com.shifttracker.app.model.UnansweredVisit
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * Tells working at a place from just visiting it, and picks the clock times to offer.
 *
 * Someone who arrives at 10:50 usually starts at 11:00, so questions offer the nearest full hour.
 * The detected time always stays with the shift.
 */
object StayRules {

    /** Even without a minimum stay, a visit this short is not worth a question afterwards. */
    val SHORTEST_VISIT_TO_ASK_ABOUT: Duration = Duration.ofMinutes(30)

    /** The nearest multiple of [minutes] on the local clock. Halfway goes up. 0 keeps the time. */
    fun nearest(time: Instant, minutes: Int, zone: ZoneId): Instant {
        if (minutes <= 0) return time
        val hour = time.atZone(zone).truncatedTo(ChronoUnit.HOURS).toInstant()
        val step = Duration.ofMinutes(minutes.toLong()).toMillis()
        val steps = (Duration.between(hour, time).toMillis() + step / 2) / step
        return hour.plusMillis(steps * step)
    }

    /**
     * The start to offer for an arrival. Never in the future, and never before [previousEnd], the
     * end of the shift before it.
     */
    fun startFor(
        arrivedAt: Instant,
        settings: TrackingSettings,
        zone: ZoneId,
        now: Instant,
        previousEnd: Instant? = null,
    ): Instant {
        val rounded = nearest(arrivedAt, settings.roundingMinutes, zone)
        val start = if (rounded <= now) rounded else arrivedAt
        return if (previousEnd != null && start < previousEnd && previousEnd <= now) previousEnd else start
    }

    /** The end to offer for a departure. Never in the future or before the shift began. */
    fun endFor(
        leftAt: Instant,
        settings: TrackingSettings,
        zone: ZoneId,
        now: Instant,
        start: Instant,
    ): Instant {
        val rounded = nearest(leftAt, settings.roundingMinutes, zone)
        return if (rounded <= now && rounded > start) rounded else leftAt
    }

    /** The times to offer for a visit nobody answered for while it lasted. */
    fun timesFor(
        visit: UnansweredVisit,
        settings: TrackingSettings,
        zone: ZoneId,
        now: Instant,
    ): Pair<Instant, Instant> {
        val start = nearest(visit.arrivedAt, settings.roundingMinutes, zone)
        val end = nearest(visit.leftAt, settings.roundingMinutes, zone)
        return if (start < end && end <= now) start to end else visit.arrivedAt to visit.leftAt
    }

    /** When the user has been there long enough to be working, and the offered start has passed. */
    fun askAt(arrivedAt: Instant, settings: TrackingSettings, zone: ZoneId): Instant {
        if (settings.stayMinutes == 0) return arrivedAt
        return maxOf(
            arrivedAt.plus(settings.minimumStay),
            nearest(arrivedAt, settings.roundingMinutes, zone),
        )
    }

    fun isWorthAsking(visit: UnansweredVisit, settings: TrackingSettings): Boolean =
        Duration.between(visit.arrivedAt, visit.leftAt) >=
            maxOf(settings.minimumStay, SHORTEST_VISIT_TO_ASK_ABOUT)

    /** Coming back by then continues the visit, for example after a cigarette outside. */
    fun returnDeadline(visit: UnansweredVisit, settings: TrackingSettings): Instant =
        (if (visit.departureSeen) visit.leftAt else visit.departureReceivedAt).plus(settings.gracePeriod)
}

/**
 * Up to when this end covers location events. A shift that ended at 13:00 because the user left at
 * 12:40 must not swallow a return at 12:55.
 */
val ShiftTime.coversEventsUntil: Instant
    get() = minOf(at, detectedAt ?: at)
