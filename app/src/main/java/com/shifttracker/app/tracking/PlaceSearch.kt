package com.shifttracker.app.tracking

import android.content.Context
import com.shifttracker.app.format.AppLanguage
import android.location.Address
import android.location.Geocoder
import android.os.Build
import android.telephony.TelephonyManager
import androidx.core.content.getSystemService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.IllformedLocaleException
import java.util.Locale
import kotlin.coroutines.resume

/**
 * @param name of the shop, cafe or other place. Null for a plain address, a street or a town.
 */
data class FoundPlace(
    val name: String?,
    val address: String,
    val latitude: Double,
    val longitude: Double,
)

/**
 * Looks up a place typed on the map screen.
 *
 * Photon searches OpenStreetMap, so it knows the same shops as the map. If it finds nothing or
 * cannot be reached, the service built into Android is asked.
 */
class PlaceSearch(private val context: Context) {

    /**
     * Prefers places near the given position.
     * Null if the lookup did not work, for example without internet.
     */
    suspend fun find(query: String, latitude: Double?, longitude: Double?): List<FoundPlace>? {
        val found = askPhoton(query, latitude, longitude)
        if (!found.isNullOrEmpty()) return found
        return askAndroid(query) ?: found
    }

    /** The country the phone is in, for when its position is unknown. Needs no permission. */
    suspend fun country(): FoundPlace? {
        val phone = context.getSystemService<TelephonyManager>()
        val code = phone?.networkCountryIso?.ifBlank { null }
            ?: phone?.simCountryIso?.ifBlank { null }
            ?: AppLanguage.phoneLocale(context).country
        val name = try {
            Locale.Builder().setRegion(code).build().getDisplayCountry(Locale.ENGLISH)
        } catch (_: IllformedLocaleException) {
            ""
        }
        return if (name.isBlank()) null else find(name, null, null)?.firstOrNull()
    }

    private suspend fun askPhoton(
        query: String,
        latitude: Double?,
        longitude: Double?,
    ): List<FoundPlace>? = withContext(Dispatchers.IO) {
        try {
            val connection =
                URL(Photon.url(query, latitude, longitude)).openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = TIMEOUT_MILLIS
                connection.readTimeout = TIMEOUT_MILLIS
                connection.setRequestProperty("User-Agent", "ShiftTracker-Android")
                if (connection.responseCode == HttpURLConnection.HTTP_OK) {
                    Photon.parse(connection.inputStream.bufferedReader().use { it.readText() })
                } else {
                    null
                }
            } finally {
                connection.disconnect()
            }
        } catch (_: IOException) {
            null
        }
    }

    private suspend fun askAndroid(query: String): List<FoundPlace>? {
        if (!Geocoder.isPresent()) return null
        val geocoder = Geocoder(context, Locale.getDefault())
        val addresses = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            suspendCancellableCoroutine { continuation ->
                geocoder.getFromLocationName(
                    query,
                    MOST_RESULTS,
                    object : Geocoder.GeocodeListener {
                        override fun onGeocode(addresses: MutableList<Address>) {
                            if (continuation.isActive) continuation.resume(addresses.toList())
                        }

                        override fun onError(errorMessage: String?) {
                            if (continuation.isActive) continuation.resume(null)
                        }
                    },
                )
            }
        } else {
            withContext(Dispatchers.IO) {
                try {
                    @Suppress("DEPRECATION") // The replacement needs Android 13.
                    geocoder.getFromLocationName(query, MOST_RESULTS)
                } catch (_: IOException) {
                    null
                }
            }
        }
        return addresses?.filter { it.hasLatitude() && it.hasLongitude() }?.map { address ->
            FoundPlace(
                name = null,
                address = address.getAddressLine(0) ?: address.featureName ?: query,
                latitude = address.latitude,
                longitude = address.longitude,
            )
        }
    }

    private companion object {
        const val MOST_RESULTS = 5
        const val TIMEOUT_MILLIS = 8_000
    }
}
