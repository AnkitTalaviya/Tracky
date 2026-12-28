package com.shifttracker.app.ui.workplaces

import android.Manifest
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.shifttracker.app.R
import com.shifttracker.app.tracking.FoundPlace
import com.shifttracker.app.tracking.LocationFix
import com.shifttracker.app.ui.common.CardAction
import com.shifttracker.app.ui.common.ConfirmDialog
import com.shifttracker.app.ui.common.NoticeCard
import com.shifttracker.app.ui.common.NoticeTone
import com.shifttracker.app.ui.common.Page
import com.shifttracker.app.ui.common.PageMargin
import com.shifttracker.app.ui.common.openSafely
import com.shifttracker.app.ui.common.rememberPermissionRequest
import kotlinx.coroutines.launch
import org.maplibre.android.geometry.LatLng

private const val STREET_ZOOM = 16.0
private const val COUNTRY_ZOOM = 5.0
private const val WORLD_ZOOM = 1.0

/** Zoomed out further than this, the middle of the map says nothing about where to search. */
private const val WIDEST_SEARCH_ZOOM = 7.0
private const val COPYRIGHT_URL = "https://www.openstreetmap.org/copyright"

/** The map is light in both themes, so its marker does not follow the theme either. */
private val MarkerColor = Color(0xFF006B4F)

/** @param name of the shop or other place, or null if only a spot was chosen. */
data class PickedPlace(val latitude: Double, val longitude: Double, val name: String?)

/** Lets the user pick the workplace on a map. Nothing is loaded before this screen opens. */
@Composable
fun MapPickerScreen(
    start: LatLng?,
    radiusMeters: Int,
    viewModel: WorkplaceEditorViewModel,
    onPick: (PickedPlace) -> Unit,
    onClose: () -> Unit,
) {
    BackHandler(onBack = onClose)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var picked by rememberSaveable { mutableStateOf(start) }
    var pickedName by rememberSaveable { mutableStateOf<String?>(null) }
    var here by rememberSaveable { mutableStateOf<LatLng?>(null) }
    val camera = rememberMapCamera(
        start = start ?: LatLng(20.0, 0.0),
        zoom = if (start != null) STREET_ZOOM else WORLD_ZOOM,
    )
    // The map appears once it is known where to begin, so it never shows some other continent.
    var ready by rememberSaveable { mutableStateOf(start != null) }
    var problem by rememberSaveable { mutableStateOf<Int?>(null) }
    var askForLocation by rememberSaveable { mutableStateOf(false) }
    var locating by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }

    fun showMyArea(mayAsk: Boolean) {
        if (locating) return
        problem = null
        locating = true
        scope.launch {
            val fix = viewModel.position(fresh = true)
            locating = false
            when (fix) {
                is LocationFix.Found -> LatLng(fix.latitude, fix.longitude).let {
                    here = it
                    camera.show(it, STREET_ZOOM)
                }

                LocationFix.NoPermission, LocationFix.OnlyApproximate -> askForLocation = mayAsk
                LocationFix.LocationOff -> problem = R.string.location_is_off_text
                LocationFix.NotFound -> problem = R.string.location_not_found_text
            }
        }
    }

    val permission = rememberPermissionRequest(
        Manifest.permission.ACCESS_FINE_LOCATION,
        Manifest.permission.ACCESS_COARSE_LOCATION,
        onAnswer = { showMyArea(mayAsk = false) },
    )

    LaunchedEffect(Unit) {
        if (ready) return@LaunchedEffect
        val fix = viewModel.position(fresh = false)
        if (fix is LocationFix.Found) {
            LatLng(fix.latitude, fix.longitude).let {
                here = it
                camera.show(it, STREET_ZOOM)
            }
        } else {
            // Most people work in one town, so another workplace is the next best guess.
            val other = viewModel.anyWorkplace()
            if (other != null) {
                camera.show(LatLng(other.latitude, other.longitude), STREET_ZOOM)
            } else {
                viewModel.country()?.let {
                    camera.show(LatLng(it.latitude, it.longitude), COUNTRY_ZOOM)
                }
            }
            when (fix) {
                LocationFix.LocationOff -> problem = R.string.location_is_off_text
                LocationFix.NotFound -> problem = R.string.location_not_found_text
                else -> askForLocation = true
            }
        }
        ready = true
    }

    Page(
        title = stringResource(R.string.map_title),
        onBack = onClose,
        actions = {
            TextButton(
                onClick = {
                    picked?.let { onPick(PickedPlace(it.latitude, it.longitude, pickedName)) }
                },
                enabled = picked != null,
            ) {
                Text(stringResource(R.string.map_use))
            }
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            AddressSearch(
                viewModel = viewModel,
                near = {
                    camera.position.takeIf { ready && it.zoom >= WIDEST_SEARCH_ZOOM }?.target
                },
            ) { place ->
                val position = LatLng(place.latitude, place.longitude)
                picked = position
                pickedName = place.name
                problem = null
                camera.show(position, STREET_ZOOM)
            }
            Text(
                when {
                    problem != null -> stringResource(problem ?: R.string.map_hint)
                    picked == null -> stringResource(R.string.map_hint)
                    pickedName != null ->
                        stringResource(R.string.map_picked_name, pickedName.orEmpty())

                    else -> stringResource(R.string.map_picked_hint)
                },
                Modifier.padding(horizontal = PageMargin, vertical = 8.dp),
                style = MaterialTheme.typography.bodyMedium,
            )
            Box(
                Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
                val description = stringResource(R.string.map_description)
                if (ready) WorkplaceMap(
                    camera = camera,
                    picked = picked,
                    here = here,
                    radiusMeters = radiusMeters,
                    color = MarkerColor,
                    attempt = attempt,
                    onTap = { place, name ->
                        picked = place
                        pickedName = name
                        problem = null
                    },
                    onLoaded = {
                        loading = false
                        failed = false
                    },
                    onFailed = {
                        loading = false
                        failed = true
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .semantics { contentDescription = description },
                )
                if (loading) CircularProgressIndicator(Modifier.align(Alignment.Center))
                Column(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 12.dp, bottom = 36.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MapButton(stringResource(R.string.map_my_area), { showMyArea(mayAsk = true) }) {
                        if (locating) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(painterResource(R.drawable.ic_my_location), null)
                        }
                    }
                    MapButton(stringResource(R.string.map_zoom_in), { camera.zoomBy(1.0) }) {
                        Text("+", style = MaterialTheme.typography.titleLarge)
                    }
                    MapButton(stringResource(R.string.map_zoom_out), { camera.zoomBy(-1.0) }) {
                        Text("−", style = MaterialTheme.typography.titleLarge)
                    }
                }
                // The licence of the map data requires this credit.
                Text(
                    stringResource(R.string.map_credit),
                    Modifier
                        .align(Alignment.BottomStart)
                        .clickable {
                            context.openSafely(Intent(Intent.ACTION_VIEW, COPYRIGHT_URL.toUri()))
                        }
                        .background(Color.White.copy(alpha = 0.85f))
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    color = Color.Black,
                    style = MaterialTheme.typography.labelSmall,
                )
                if (failed) {
                    NoticeCard(
                        title = stringResource(R.string.map_failed),
                        text = stringResource(R.string.map_failed_text),
                        tone = NoticeTone.ATTENTION,
                        icon = R.drawable.ic_warning,
                        primary = CardAction(stringResource(R.string.try_again)) {
                            failed = false
                            loading = true
                            attempt++
                        },
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(PageMargin),
                    )
                }
            }
        }
    }

    if (askForLocation) {
        ConfirmDialog(
            title = stringResource(R.string.map_my_area),
            text = stringResource(R.string.map_my_area_text),
            confirmLabel = stringResource(
                if (permission.opensSettings) R.string.open_settings else R.string.go_on,
            ),
            onConfirm = permission.launch,
            onDismiss = { askForLocation = false },
        )
    }
}

@Composable
private fun MapButton(label: String, onClick: () -> Unit, content: @Composable () -> Unit) {
    FilledTonalIconButton(
        onClick = onClick,
        modifier = Modifier
            .size(48.dp)
            .semantics { contentDescription = label },
    ) { content() }
}

@Composable
private fun AddressSearch(
    viewModel: WorkplaceEditorViewModel,
    near: () -> LatLng?,
    onFound: (FoundPlace) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    var query by rememberSaveable { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf<List<FoundPlace>>(emptyList()) }
    var message by rememberSaveable { mutableStateOf<Int?>(null) }

    fun search() {
        if (query.isBlank() || searching) return
        focus.clearFocus()
        searching = true
        scope.launch {
            val middle = near()
            val found = viewModel.search(query.trim(), middle?.latitude, middle?.longitude)
            searching = false
            results = found.orEmpty()
            message = when {
                found == null -> R.string.map_search_failed
                found.isEmpty() -> R.string.map_search_empty
                else -> null
            }
        }
    }

    Column(Modifier.padding(horizontal = PageMargin)) {
        OutlinedTextField(
            value = query,
            onValueChange = {
                query = it
                message = null
            },
            label = { Text(stringResource(R.string.map_search)) },
            singleLine = true,
            supportingText = message?.let { { Text(stringResource(it)) } },
            isError = message != null,
            trailingIcon = {
                if (searching) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                } else {
                    IconButton(::search) {
                        Icon(painterResource(R.drawable.ic_search), stringResource(R.string.map_search))
                    }
                }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { search() }),
            modifier = Modifier.fillMaxWidth(),
        )
        if (results.isNotEmpty()) {
            Surface(shape = MaterialTheme.shapes.medium, tonalElevation = 2.dp) {
                Box(Modifier.heightIn(max = 240.dp), Alignment.TopStart) {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        results.forEach { place ->
                            ListItem(
                                onClick = {
                                    results = emptyList()
                                    onFound(place)
                                },
                                supportingContent = place.name?.let { { Text(place.address) } },
                            ) { Text(place.name ?: place.address) }
                        }
                    }
                }
            }
        }
    }
}
