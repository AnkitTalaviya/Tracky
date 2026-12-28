package com.shifttracker.app.domain

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private const val EARTH_RADIUS_METERS = 6_371_008.8
private const val STEPS = 64

/**
 * The edge of a circle on the ground, as pairs of latitude and longitude. The last point repeats the
 * first. Accurate for the few hundred metres around a workplace, not for large circles.
 */
fun circleAround(
    latitude: Double,
    longitude: Double,
    radiusMeters: Double,
): List<Pair<Double, Double>> {
    val reach = Math.toDegrees(radiusMeters / EARTH_RADIUS_METERS)
    // Meridians move closer together towards the poles.
    val sideways = reach / cos(Math.toRadians(latitude)).coerceAtLeast(0.01)
    return List(STEPS + 1) { step ->
        val angle = 2 * PI * (step % STEPS) / STEPS
        latitude + reach * cos(angle) to longitude + sideways * sin(angle)
    }
}
