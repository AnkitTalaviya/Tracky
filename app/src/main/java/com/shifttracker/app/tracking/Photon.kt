package com.shifttracker.app.tracking

import kotlinx.serialization.SerialName
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.URLEncoder
import java.util.Locale

/** Requests and answers of the free OpenStreetMap search at photon.komoot.io. */
object Photon {
    private const val ADDRESS = "https://photon.komoot.io/api/"
    private const val MOST_RESULTS = 8

    /** Streets, towns and countries have names too, but nobody works at a place called "Berlin". */
    private val AREAS = setOf("highway", "place", "boundary", "landuse", "natural", "waterway")

    private val json = Json { ignoreUnknownKeys = true }

    fun url(query: String, latitude: Double?, longitude: Double?): String = buildString {
        append(ADDRESS).append("?limit=").append(MOST_RESULTS)
        append("&q=").append(URLEncoder.encode(query, "UTF-8"))
        if (latitude != null && longitude != null) {
            // Rounded to about a kilometre. The search does not need to know more.
            append("&lat=%.2f&lon=%.2f&zoom=14".format(Locale.ROOT, latitude, longitude))
        }
    }

    /** Null if the answer cannot be read. */
    fun parse(answer: String): List<FoundPlace>? = try {
        json.decodeFromString<Answer>(answer).features.mapNotNull { it.toPlace() }.distinct()
    } catch (_: SerializationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun Feature.toPlace(): FoundPlace? {
        val (longitude, latitude) = geometry.coordinates.takeIf { it.size >= 2 } ?: return null
        val isArea = properties.key in AREAS
        val name = properties.name?.takeIf { it.isNotBlank() }
        val street = listOfNotNull(properties.street, properties.houseNumber)
            .joinToString(" ").takeIf { properties.street != null }
        val town = listOfNotNull(properties.postcode, properties.city)
            .joinToString(" ").ifBlank { null }
        val address = listOfNotNull(name.takeIf { isArea }, street, town, properties.country)
            .distinct().joinToString(", ")
        if (name == null && address.isBlank()) return null
        return FoundPlace(name.takeUnless { isArea }, address, latitude, longitude)
    }

    @Serializable
    private data class Answer(val features: List<Feature>)

    @Serializable
    private data class Feature(val geometry: Geometry, val properties: Properties)

    @Serializable
    private data class Geometry(val coordinates: List<Double>)

    @Serializable
    private data class Properties(
        val name: String? = null,
        val street: String? = null,
        @SerialName("housenumber") val houseNumber: String? = null,
        val postcode: String? = null,
        val city: String? = null,
        val country: String? = null,
        @SerialName("osm_key") val key: String? = null,
    )
}
