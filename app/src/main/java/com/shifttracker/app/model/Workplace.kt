package com.shifttracker.app.model

import androidx.room3.Entity
import androidx.room3.PrimaryKey
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** A place of work and the circle around it that Android watches. */
@Entity(tableName = "workplaces")
data class Workplace(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val radiusMeters: Int = DEFAULT_RADIUS_METERS,
    /** Whether this place takes part in automatic tracking. */
    val enabled: Boolean = true,
    /** Pay per hour here, in [com.shifttracker.app.domain.Money] units. Null uses the standard rate. */
    val hourlyRate: Long? = null,
) {
    /** Identifies the watched circle. A different value means the geofence has to be registered again. */
    val geofenceSignature: String
        get() = "$latitude,$longitude,$radiusMeters"

    /** True when the two circles share ground, so the phone can be at both places at once. */
    fun overlaps(other: Workplace): Boolean =
        distanceMeters(other) < radiusMeters + other.radiusMeters

    private fun distanceMeters(other: Workplace): Double {
        val lat1 = Math.toRadians(latitude)
        val lat2 = Math.toRadians(other.latitude)
        val dLat = lat2 - lat1
        val dLon = Math.toRadians(other.longitude - longitude)
        val h = sin(dLat / 2).pow(2) + cos(lat1) * cos(lat2) * sin(dLon / 2).pow(2)
        return 2 * EARTH_RADIUS_METERS * asin(sqrt(h.coerceIn(0.0, 1.0)))
    }

    companion object {
        const val DEFAULT_RADIUS_METERS = 150

        /** Google advises at least 100–150 m, because Wi-Fi positioning is only good to about 50 m. */
        const val MIN_RADIUS_METERS = 100
        const val MAX_RADIUS_METERS = 1000

        /** Android allows an app 100 geofences. */
        const val MAX_WATCHED = 100

        private const val EARTH_RADIUS_METERS = 6_371_000.0
    }
}
