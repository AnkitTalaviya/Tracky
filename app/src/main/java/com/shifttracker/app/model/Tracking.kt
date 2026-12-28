package com.shifttracker.app.model

import androidx.room3.Entity
import androidx.room3.ForeignKey
import androidx.room3.Index
import androidx.room3.PrimaryKey
import java.time.Duration
import java.time.Instant

enum class Transition { ARRIVED, LEFT }

/** A geofence report for one workplace. It deliberately carries no coordinates. */
data class GeofenceEvent(
    val workplaceId: Long,
    val transition: Transition,
    /** Time of the location fix that showed the crossing. */
    val detectedAt: Instant,
    /** Time the app was told about it. */
    val receivedAt: Instant,
) {
    val deliveredLate: Boolean
        get() = Duration.between(detectedAt, receivedAt) > LATE_DELIVERY

    companion object {
        /** Google quotes up to about 6 minutes of normal latency. Anything well past that is odd. */
        val LATE_DELIVERY: Duration = Duration.ofMinutes(15)
    }
}

enum class Presence { UNKNOWN, INSIDE, OUTSIDE }

/** What the app knows about the phone and one workplace. Holds the latest state, never a trail. */
@Entity(
    tableName = "workplace_monitoring",
    foreignKeys = [
        ForeignKey(
            entity = Workplace::class,
            parentColumns = ["id"],
            childColumns = ["workplaceId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class WorkplaceMonitoring(
    @PrimaryKey val workplaceId: Long,
    val presence: Presence = Presence.UNKNOWN,
    /** Detection time of the newest event handled, used to spot repeated and out-of-order events. */
    val lastEventAt: Instant? = null,
    /**
     * True from the moment a geofence is registered until its first report. That first report says
     * where the phone is now. It is not proof of a crossing at that moment.
     */
    val awaitingFirstReport: Boolean = true,
    /** The circle Android is currently watching, or null when none is registered. */
    val registeredSignature: String? = null,
    /** Arrivals only suggest a shift until then, because the user just stopped or undid one here. */
    val autoStartPausedUntil: Instant? = null,
)

enum class PendingEndStage {
    /** Counting down. Returning in time cancels the end. */
    GRACE_PERIOD,

    /** The grace period is over and the user has to say when, or whether, the shift ended. */
    WAITING_FOR_ANSWER,
}

/** The phone left the workplace of the running shift, and the shift is about to end. */
@Entity(
    tableName = "pending_ends",
    foreignKeys = [
        ForeignKey(
            entity = Shift::class,
            parentColumns = ["id"],
            childColumns = ["shiftId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class PendingEnd(
    @PrimaryKey val shiftId: Long,
    val workplaceId: Long,
    /** When the phone was found outside. This becomes the end of the shift, not the end of the grace period. */
    val leftAt: Instant,
    val receivedAt: Instant,
    /** Returning up to this moment cancels the end. */
    val graceEndsAt: Instant,
    /** When the app acts on it. Later than [graceEndsAt] if the event itself arrived late. */
    val actAt: Instant,
    val stage: PendingEndStage = PendingEndStage.GRACE_PERIOD,
    /** False when tracking was interrupted, so the real leaving time is unknown and must be asked. */
    val departureSeen: Boolean = true,
)

enum class ArrivalReason {
    /** Nothing is scheduled at this time. */
    NO_SCHEDULE,

    /** The user wants to be asked every time. */
    ASK_FIRST,

    /** The user stopped or undid a shift here moments ago. */
    RECENTLY_STOPPED,

    /** Another shift is still running. */
    OTHER_SHIFT_RUNNING,

    /** Scheduled, so the shift starts by itself once the user has stayed long enough. */
    SCHEDULED,
}

/** An arrival that has not started a shift: too recent to tell, or waiting for the user. */
@Entity(
    tableName = "waiting_arrivals",
    foreignKeys = [
        ForeignKey(
            entity = Workplace::class,
            parentColumns = ["id"],
            childColumns = ["workplaceId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class WaitingArrival(
    @PrimaryKey val workplaceId: Long,
    val arrivedAt: Instant,
    val receivedAt: Instant,
    val reason: ArrivalReason,
    val uncertain: Boolean,
    /**
     * When the user will have stayed long enough to be asked, or for the shift to start. Null once
     * the question was asked, and while another shift is running.
     */
    val askAt: Instant? = null,
)

/**
 * The user was at a workplace and left again without a shift having been started.
 *
 * Coming back soon continues the visit. Otherwise a short one is forgotten, and after a long one the
 * user is asked whether it was work, so that a missed notification does not lose a shift.
 */
@Entity(
    tableName = "unanswered_visits",
    foreignKeys = [
        ForeignKey(
            entity = Workplace::class,
            parentColumns = ["id"],
            childColumns = ["workplaceId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("workplaceId")],
)
data class UnansweredVisit(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val workplaceId: Long,
    val arrivedAt: Instant,
    val arrivalReceivedAt: Instant,
    val leftAt: Instant,
    val departureReceivedAt: Instant,
    val reason: ArrivalReason,
    val uncertain: Boolean,
    /** False when tracking was interrupted, so the real leaving time is unknown. */
    val departureSeen: Boolean,
    /** When to decide about it. Null once the user was asked. */
    val askAt: Instant?,
)

/** What the app did with an event. Shown in the tracking log so odd results can be explained. */
enum class EventOutcome {
    SHIFT_STARTED,
    START_SUGGESTED,
    ARRIVAL_WAITING,
    ARRIVAL_HELD,
    END_CANCELLED,
    SHIFT_REOPENED,
    GRACE_STARTED,
    IGNORED_REPEATED,
    IGNORED_OUT_OF_ORDER,
    IGNORED_ALREADY_ON_SHIFT,
    IGNORED_ALREADY_RECORDED,
    IGNORED_NO_ACTIVE_SHIFT,
    IGNORED_OTHER_WORKPLACE,
    IGNORED_BEFORE_SHIFT,
    IGNORED_NOT_SEEN_HERE,
    IGNORED_TRACKING_OFF,
}

enum class LogKind { ARRIVED, LEFT, WATCHING_STARTED, WATCHING_INTERRUPTED }

/** One line of the tracking log. Records a workplace and times, never a position. */
@Entity(tableName = "tracking_log", indices = [Index("receivedAt")])
data class TrackingLogEntry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val kind: LogKind,
    val workplaceName: String? = null,
    val detectedAt: Instant,
    val receivedAt: Instant,
    val outcome: EventOutcome? = null,
    /** Name of the [TrackingBlocker] for [LogKind.WATCHING_INTERRUPTED]. */
    val detail: String? = null,
)
