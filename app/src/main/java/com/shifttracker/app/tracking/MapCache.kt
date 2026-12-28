package com.shifttracker.app.tracking

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.maplibre.android.MapLibre
import org.maplibre.android.offline.OfflineManager
import kotlin.coroutines.resume

/** The parts of the map that were looked at. The map library keeps them to show them faster. */
class MapCache(private val context: Context) {

    suspend fun clear() {
        // The library is not started just for this if the map was never opened.
        if (!context.filesDir.resolve(FILE_NAME).exists()) return
        withTimeoutOrNull(MAX_WAIT_MILLIS) {
            withContext(Dispatchers.Main) {
                MapLibre.getInstance(context)
                suspendCancellableCoroutine { continuation ->
                    OfflineManager.getInstance(context).clearAmbientCache(
                        object : OfflineManager.FileSourceCallback {
                            override fun onSuccess() {
                                if (continuation.isActive) continuation.resume(Unit)
                            }

                            override fun onError(message: String) {
                                if (continuation.isActive) continuation.resume(Unit)
                            }
                        },
                    )
                }
            }
        }
    }

    private companion object {
        const val FILE_NAME = "mbgl-offline.db"
        const val MAX_WAIT_MILLIS = 5_000L
    }
}
