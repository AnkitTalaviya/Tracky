package com.shifttracker.app.domain

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

class MapCircleTest {

    @Test
    fun `every point of the edge is one radius away`() {
        for ((latitude, longitude) in listOf(52.52 to 13.405, -33.87 to 151.21, 0.0 to 0.0)) {
            for (radius in listOf(100.0, 150.0, 1_000.0)) {
                circleAround(latitude, longitude, radius).forEach { (lat, lon) ->
                    assertThat(distance(latitude, longitude, lat, lon))
                        .isWithin(radius * 0.01).of(radius)
                }
            }
        }
    }

    @Test
    fun `the edge is closed`() {
        val edge = circleAround(52.52, 13.405, 150.0)
        assertThat(edge.last()).isEqualTo(edge.first())
    }

    /** Haversine formula. */
    private fun distance(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val a = sin(Math.toRadians(lat2 - lat1) / 2).pow(2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
            sin(Math.toRadians(lon2 - lon1) / 2).pow(2)
        return 2 * 6_371_008.8 * asin(sqrt(a))
    }
}
