package com.shifttracker.app.tracking

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import androidx.core.location.LocationManagerCompat
import com.google.android.gms.location.CurrentLocationRequest
import com.google.android.gms.location.Granularity
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

sealed interface LocationFix {
    data class Found(
        val latitude: Double,
        val longitude: Double,
        val accuracyMeters: Int,
    ) : LocationFix

    data object LocationOff : LocationFix

    data object NoPermission : LocationFix

    /** Only the approximate location is allowed, which cannot place a workplace. */
    data object OnlyApproximate : LocationFix

    data object NotFound : LocationFix
}

/** Asks for the position once, when the user places a workplace or opens the map for it. */
class CurrentLocation(private val context: Context, private val device: DeviceState) {

    /**
     * Where to open the map. The approximate location is good enough for that.
     *
     * @param fresh measures again. Otherwise a recent position is used, which is there at once.
     */
    suspend fun forMap(fresh: Boolean): LocationFix {
        val readiness = device.read()
        if (readiness.locationAccess == LocationAccess.NONE) return LocationFix.NoPermission
        if (!readiness.locationEnabled) return LocationFix.LocationOff
        val location = try {
            withTimeoutOrNull(if (fresh) MAX_WAIT_MILLIS else MAP_WAIT_MILLIS) {
                if (readiness.playServicesAvailable) {
                    fromPlayServices(
                        maxAgeMillis = if (fresh) MAX_AGE_MILLIS else MAP_MAX_AGE_MILLIS,
                        granularity = Granularity.GRANULARITY_PERMISSION_LEVEL,
                    )
                } else {
                    fromPlatform()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: SecurityException) {
            return LocationFix.NoPermission
        } catch (_: Exception) {
            null
        }
        return location?.let {
            LocationFix.Found(it.latitude, it.longitude, it.accuracy.toInt().coerceAtLeast(1))
        } ?: LocationFix.NotFound
    }

    suspend fun measure(): LocationFix {
        val readiness = device.read()
        when {
            readiness.locationAccess == LocationAccess.NONE -> return LocationFix.NoPermission
            readiness.locationAccess == LocationAccess.APPROXIMATE ->
                return LocationFix.OnlyApproximate

            !readiness.locationEnabled -> return LocationFix.LocationOff
        }
        val location = try {
            if (readiness.playServicesAvailable) fromPlayServices() else fromPlatform()
        } catch (e: CancellationException) {
            throw e
        } catch (_: SecurityException) {
            return LocationFix.NoPermission
        } catch (_: Exception) {
            null
        }
        return location?.let {
            LocationFix.Found(it.latitude, it.longitude, it.accuracy.toInt().coerceAtLeast(1))
        } ?: LocationFix.NotFound
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @SuppressLint("MissingPermission")
    private suspend fun fromPlayServices(
        maxAgeMillis: Long = MAX_AGE_MILLIS,
        granularity: Int = Granularity.GRANULARITY_FINE,
    ): Location? {
        val request = CurrentLocationRequest.Builder()
            .setPriority(Priority.PRIORITY_HIGH_ACCURACY)
            .setGranularity(granularity)
            .setMaxUpdateAgeMillis(maxAgeMillis)
            .setDurationMillis(MAX_WAIT_MILLIS)
            .build()
        val cancellation = CancellationTokenSource()
        return LocationServices.getFusedLocationProviderClient(context)
            .getCurrentLocation(request, cancellation.token)
            .await(cancellation)
    }

    /** For phones without Google Play services. They can place workplaces but not watch them. */
    @SuppressLint("MissingPermission")
    private suspend fun fromPlatform(): Location? {
        val manager = context.getSystemService<LocationManager>() ?: return null
        val provider = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(LocationManager.FUSED_PROVIDER)
            add(LocationManager.GPS_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
        }.firstOrNull { LocationManagerCompat.hasProvider(manager, it) && manager.isProviderEnabled(it) }
            ?: return null
        return suspendCancellableCoroutine { continuation ->
            val signal = CancellationSignal()
            continuation.invokeOnCancellation { signal.cancel() }
            LocationManagerCompat.getCurrentLocation(
                manager,
                provider,
                signal,
                ContextCompat.getMainExecutor(context),
            ) { location -> if (continuation.isActive) continuation.resume(location) }
        }
    }

    private companion object {
        const val MAX_AGE_MILLIS = 10_000L
        const val MAX_WAIT_MILLIS = 30_000L
        const val MAP_MAX_AGE_MILLIS = 15 * 60_000L
        const val MAP_WAIT_MILLIS = 8_000L
    }
}
