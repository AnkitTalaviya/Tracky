package com.shifttracker.app.model

import java.time.Duration

enum class ArrivalAction { START_AUTOMATICALLY, ASK }

enum class DepartureAction { END_AUTOMATICALLY, ASK }

/** The user's choices for automatic tracking. Off until the user turns it on. */
data class TrackingSettings(
    val automaticTracking: Boolean = false,
    val arrivalAction: ArrivalAction = ArrivalAction.ASK,
    val departureAction: DepartureAction = DepartureAction.ASK,
    val graceMinutes: Int = DEFAULT_GRACE_MINUTES,
    /** An arrival counts as work only after this long. Before that it may be a visit. */
    val stayMinutes: Int = DEFAULT_STAY_MINUTES,
    /** Starts and ends are offered at the nearest multiple of this. 0 keeps the exact time. */
    val roundingMinutes: Int = DEFAULT_ROUNDING_MINUTES,
) {
    val gracePeriod: Duration
        get() = Duration.ofMinutes(graceMinutes.toLong())

    val minimumStay: Duration
        get() = Duration.ofMinutes(stayMinutes.toLong())

    companion object {
        const val DEFAULT_STAY_MINUTES = 50
        const val DEFAULT_ROUNDING_MINUTES = 60
        val STAY_CHOICES = listOf(0, 10, 20, 30, 40, 50, 60, 75, 90, 120)
        val ROUNDING_CHOICES = listOf(0, 15, 30, 60)
        const val DEFAULT_GRACE_MINUTES = 15
        val GRACE_CHOICES = listOf(0, 5, 10, 15, 20, 30, 45, 60, 90)
    }
}

/** The first thing standing between the user and working automatic tracking. Ordered by what to fix first. */
enum class TrackingBlocker {
    PLAY_SERVICES,
    LOCATION_PERMISSION,
    PRECISE_LOCATION,
    BACKGROUND_LOCATION,
    LOCATION_OFF,
    REGISTRATION_FAILED,
}
