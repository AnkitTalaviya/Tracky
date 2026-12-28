package com.shifttracker.app.ui.workplaces

import android.graphics.PointF
import android.graphics.RectF
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.shifttracker.app.domain.circleAround
import kotlin.math.hypot
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.Point
import org.maplibre.geojson.Polygon

/** Free map from OpenStreetMap data. It needs no key and no account. */
private const val STYLE_URL = "https://tiles.openfreemap.org/styles/liberty"
private const val AREA = "workplace-area"
private const val PIN = "workplace-pin"
private const val HERE = "phone-position"

/** The shops, cafes and stops of the map style, with the zoom from which each kind is shown. */
private val PLACE_LAYERS = mapOf(
    "poi_r1" to 14f,
    "poi_r7" to 15f,
    "poi_r20" to 16f, // One step earlier than the style does, because people look for these.
    "poi_transit" to null,
)

/** How far beside a symbol a finger may land, in dp. The exact spot is tried first. */
private val TAP_REACH = listOf(2f, 16f)

/** Where the map looks. Survives turning the phone. */
@Stable
class MapCamera(position: CameraPosition) {
    var position by mutableStateOf(position)
        internal set
    internal var map by mutableStateOf<MapLibreMap?>(null)

    fun show(place: LatLng, zoom: Double) {
        // Before the map is ready, it picks this up by itself.
        position = CameraPosition.Builder().target(place).zoom(zoom).build()
        map?.animateCamera(CameraUpdateFactory.newLatLngZoom(place, zoom))
    }

    fun zoomBy(steps: Double) {
        map?.animateCamera(CameraUpdateFactory.zoomBy(steps))
    }

    companion object {
        val Saver = Saver<MapCamera, CameraPosition>(
            save = { it.position },
            restore = { MapCamera(it) },
        )
    }
}

@Composable
fun rememberMapCamera(start: LatLng, zoom: Double): MapCamera =
    rememberSaveable(saver = MapCamera.Saver) {
        MapCamera(CameraPosition.Builder().target(start).zoom(zoom).build())
    }

/**
 * The map with the chosen place and its radius.
 *
 * @param here where the phone is, if known.
 * @param onTap gets the place whose symbol or name was tapped, or else the spot without a name.
 * @param attempt raise it to load the map again after [onFailed].
 */
@Composable
fun WorkplaceMap(
    camera: MapCamera,
    picked: LatLng?,
    here: LatLng?,
    radiusMeters: Int,
    color: Color,
    attempt: Int,
    onTap: (LatLng, String?) -> Unit,
    onLoaded: () -> Unit,
    onFailed: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val density = LocalDensity.current.density
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val tap by rememberUpdatedState(onTap)
    val loaded by rememberUpdatedState(onLoaded)
    val failed by rememberUpdatedState(onFailed)
    var style by remember { mutableStateOf<Style?>(null) }

    val view = remember {
        MapLibre.getInstance(context)
        val options = MapLibreMapOptions.createFromAttributes(context)
            .camera(camera.position)
            .textureMode(true) // Drawn in step with the rest of the screen.
            .compassEnabled(false)
            .logoEnabled(false)
            .attributionEnabled(false) // The screen shows the credit as text.
            .rotateGesturesEnabled(false)
            .tiltGesturesEnabled(false)
        MapView(context, options).apply { onCreate(null) }
    }

    DisposableEffect(view, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> view.onStart()
                Lifecycle.Event.ON_RESUME -> view.onResume()
                Lifecycle.Event.ON_PAUSE -> view.onPause()
                Lifecycle.Event.ON_STOP -> view.onStop()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) view.onPause()
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) view.onStop()
            camera.map = null
            view.onDestroy()
        }
    }

    LaunchedEffect(view) {
        view.addOnDidFailLoadingMapListener { failed() }
        view.getMapAsync { map ->
            if (view.isDestroyed) return@getMapAsync
            map.cameraPosition = camera.position
            map.addOnCameraIdleListener { camera.position = map.cameraPosition }
            map.addOnMapClickListener {
                val place = map.placeAt(it, density)
                if (place == null) tap(it, null) else tap(place.position(), place.name())
                true
            }
            camera.map = map
        }
    }

    val map = camera.map
    LaunchedEffect(map, attempt) {
        map?.setStyle(Style.Builder().fromUri(STYLE_URL)) {
            it.addMarker(color.toArgb())
            style = it
            loaded()
        }
    }

    LaunchedEffect(style, here) {
        val current = style?.takeIf { it.isFullyLoaded } ?: return@LaunchedEffect
        if (here != null) {
            current.getSourceAs<GeoJsonSource>(HERE)
                ?.setGeoJson(Point.fromLngLat(here.longitude, here.latitude))
        }
    }

    LaunchedEffect(style, picked, radiusMeters) {
        val current = style?.takeIf { it.isFullyLoaded } ?: return@LaunchedEffect
        val place = picked ?: return@LaunchedEffect
        current.getSourceAs<GeoJsonSource>(PIN)
            ?.setGeoJson(Point.fromLngLat(place.longitude, place.latitude))
        val edge = circleAround(place.latitude, place.longitude, radiusMeters.toDouble())
            .map { (latitude, longitude) -> Point.fromLngLat(longitude, latitude) }
        current.getSourceAs<GeoJsonSource>(AREA)?.setGeoJson(Polygon.fromLngLats(listOf(edge)))
    }

    AndroidView(factory = { view }, modifier = modifier)
}

/** The named place that was tapped, on its symbol or its name. */
private fun MapLibreMap.placeAt(tapped: LatLng, density: Float): Feature? {
    val spot = projection.toScreenLocation(tapped)
    val layers = PLACE_LAYERS.keys.toTypedArray()
    return TAP_REACH.firstNotNullOfOrNull { reach ->
        val r = reach * density
        queryRenderedFeatures(RectF(spot.x - r, spot.y - r, spot.x + r, spot.y + r), *layers)
            .filter { it.geometry() is Point && it.name() != null }
            .minByOrNull { projection.toScreenLocation(it.position()).distanceTo(spot) }
    }
}

private fun Feature.name(): String? =
    if (hasNonNullValueForProperty("name")) {
        getStringProperty("name").trim().ifEmpty { null }
    } else {
        null
    }

private fun Feature.position(): LatLng =
    (geometry() as Point).let { LatLng(it.latitude(), it.longitude()) }

private fun PointF.distanceTo(other: PointF): Float = hypot(x - other.x, y - other.y)

private fun Style.addMarker(color: Int) {
    PLACE_LAYERS.forEach { (id, zoom) -> if (zoom != null) getLayer(id)?.minZoom = zoom }
    addSource(GeoJsonSource(HERE))
    addLayer(
        CircleLayer("$HERE-dot", HERE).withProperties(
            PropertyFactory.circleColor(Color(0xFF1A73E8).toArgb()),
            PropertyFactory.circleRadius(6f),
            PropertyFactory.circleStrokeColor(Color.White.toArgb()),
            PropertyFactory.circleStrokeWidth(2f),
        ),
    )
    addSource(GeoJsonSource(AREA))
    addSource(GeoJsonSource(PIN))
    addLayer(
        FillLayer("$AREA-fill", AREA).withProperties(
            PropertyFactory.fillColor(color),
            PropertyFactory.fillOpacity(0.2f),
        ),
    )
    addLayer(
        LineLayer("$AREA-edge", AREA).withProperties(
            PropertyFactory.lineColor(color),
            PropertyFactory.lineWidth(2f),
        ),
    )
    addLayer(
        CircleLayer("$PIN-dot", PIN).withProperties(
            PropertyFactory.circleColor(color),
            PropertyFactory.circleRadius(8f),
            PropertyFactory.circleStrokeColor(Color.White.toArgb()),
            PropertyFactory.circleStrokeWidth(3f),
        ),
    )
}
