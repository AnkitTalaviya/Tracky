package com.shifttracker.app.ui.workplaces

import android.Manifest
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.shifttracker.app.AppContainer
import com.shifttracker.app.R
import com.shifttracker.app.model.Workplace
import com.shifttracker.app.plans.PlanFile
import com.shifttracker.app.tracking.FoundPlace
import com.shifttracker.app.tracking.LocationFix
import com.shifttracker.app.ui.common.CardAction
import com.shifttracker.app.ui.common.ColumnPage
import com.shifttracker.app.ui.common.ConfirmDialog
import com.shifttracker.app.ui.common.GroupRow
import com.shifttracker.app.ui.common.LocalFormats
import com.shifttracker.app.ui.common.NoticeCard
import com.shifttracker.app.ui.common.NoticeTone
import com.shifttracker.app.ui.common.PlainCard
import com.shifttracker.app.ui.common.RateField
import com.shifttracker.app.ui.common.RowGroup
import com.shifttracker.app.ui.common.appViewModel
import com.shifttracker.app.ui.common.guardedBack
import com.shifttracker.app.ui.common.isRateValid
import com.shifttracker.app.ui.common.jsonSaver
import com.shifttracker.app.ui.common.openSafely
import com.shifttracker.app.ui.common.rememberPermissionRequest
import com.shifttracker.app.ui.settings.KeepEarlierPay
import com.shifttracker.app.ui.theme.figures
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import org.maplibre.android.geometry.LatLng
import java.time.Instant
import java.util.Locale
import kotlin.math.roundToInt

@Serializable
private data class WorkplaceForm(
    val name: String = "",
    /** The name of the place picked on the map. Replaced with the next one unless the user edits it. */
    val suggestedName: String = "",
    val latitude: Double? = null,
    val longitude: Double? = null,
    val accuracyMeters: Int? = null,
    /** Set when the location was taken just now rather than loaded. */
    val measuredAtMillis: Long? = null,
    val radiusMeters: Int = Workplace.DEFAULT_RADIUS_METERS,
    val enabled: Boolean = true,
    /** As typed. Empty for the standard rate. */
    val rate: String = "",
)

class WorkplaceEditorViewModel(private val app: AppContainer) : ViewModel() {
    private val mutableMeasuring = MutableStateFlow(false)
    val measuring = mutableMeasuring.asStateFlow()

    /** The standard rate, which applies to workplaces without their own. */
    val pay = app.settings.pay.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    suspend fun load(id: Long): Workplace? = app.workplaces.workplace(id)

    /** Another workplace, to open the map in the right town. */
    suspend fun anyWorkplace(): Workplace? = app.workplaces.all.first().firstOrNull()

    /** Looks near the given position first. */
    suspend fun search(query: String, latitude: Double?, longitude: Double?): List<FoundPlace>? =
        app.placeSearch.find(query, latitude, longitude)

    /** Where the phone is, to open the map there. */
    suspend fun position(fresh: Boolean): LocationFix = app.currentLocation.forMap(fresh)

    suspend fun country(): FoundPlace? = app.placeSearch.country()

    fun measure(onResult: (LocationFix) -> Unit) {
        if (mutableMeasuring.value) return
        mutableMeasuring.value = true
        viewModelScope.launch {
            try {
                onResult(app.currentLocation.measure())
            } finally {
                mutableMeasuring.value = false
            }
        }
    }

    // These outlive the screen, because registering the geofence can take a few seconds.
    fun save(workplace: Workplace, measuredAt: Instant?, keepEarlierPay: Boolean) {
        app.scope.launch { app.workplaces.save(workplace, measuredAt, keepEarlierPay) }
    }

    fun delete(id: Long) {
        app.scope.launch { app.workplaces.delete(id) }
    }
}

/** A fix worse than this cannot place a circle of 100 to 200 metres. */
private const val WORST_USABLE_ACCURACY = 150
private const val RADIUS_STEP = 25
private val RADIUS_RANGE =
    Workplace.MIN_RADIUS_METERS.toFloat()..Workplace.MAX_RADIUS_METERS.toFloat()

@Composable
fun WorkplaceEditorScreen(
    id: Long?,
    onClose: () -> Unit,
    viewModel: WorkplaceEditorViewModel = appViewModel(::WorkplaceEditorViewModel),
) {
    var original by rememberSaveable(stateSaver = jsonSaver()) {
        mutableStateOf(if (id == null) WorkplaceForm() else null)
    }
    var edited by rememberSaveable(stateSaver = jsonSaver()) {
        mutableStateOf<WorkplaceForm?>(original)
    }
    val formats = LocalFormats.current
    LaunchedEffect(id) {
        if (id == null || original != null) return@LaunchedEffect
        val workplace = viewModel.load(id) ?: return@LaunchedEffect onClose()
        val form = WorkplaceForm(
            name = workplace.name,
            latitude = workplace.latitude,
            longitude = workplace.longitude,
            radiusMeters = workplace.radiusMeters,
            enabled = workplace.enabled,
            rate = workplace.hourlyRate?.let(formats::editableRate).orEmpty(),
        )
        original = form
        edited = form
    }

    val pay by viewModel.pay.collectAsStateWithLifecycle()
    var keepEarlierPay by rememberSaveable { mutableStateOf(true) }
    var askDelete by rememberSaveable { mutableStateOf(false) }
    var showMap by rememberSaveable { mutableStateOf(false) }
    val back = guardedBack(edited != original, onClose)
    val title = if (id == null) R.string.add_workplace else R.string.edit_workplace
    val form = edited
    val latitude = form?.latitude
    val longitude = form?.longitude

    if (showMap && form != null) {
        MapPickerScreen(
            start = if (latitude != null && longitude != null) LatLng(latitude, longitude) else null,
            radiusMeters = form.radiusMeters,
            viewModel = viewModel,
            onPick = { place ->
                showMap = false
                // Not measured on the spot, so it says nothing about where the phone is.
                val mayName = form.name.isBlank() || form.name == form.suggestedName
                edited = edited?.copy(
                    name = if (mayName) place.name.orEmpty() else form.name,
                    suggestedName = place.name.orEmpty(),
                    latitude = place.latitude,
                    longitude = place.longitude,
                    accuracyMeters = null,
                    measuredAtMillis = null,
                )
            },
            onClose = { showMap = false },
        )
        return
    }

    ColumnPage(
        title = stringResource(title),
        onBack = back,
        actions = {
            if (id != null) {
                IconButton({ askDelete = true }) {
                    Icon(
                        painterResource(R.drawable.ic_delete),
                        stringResource(R.string.delete_workplace),
                    )
                }
            }
            TextButton(
                enabled = form != null && form.name.isNotBlank() && isRateValid(form.rate) &&
                    latitude != null && longitude != null,
                onClick = {
                    if (form != null && latitude != null && longitude != null) {
                        viewModel.save(
                            Workplace(
                                id = id ?: 0,
                                name = form.name.trim(),
                                latitude = latitude,
                                longitude = longitude,
                                radiusMeters = form.radiusMeters,
                                enabled = form.enabled,
                                hourlyRate = formats.parseRate(form.rate),
                            ),
                            form.measuredAtMillis?.let(Instant::ofEpochMilli),
                            keepEarlierPay,
                        )
                        onClose()
                    }
                },
            ) { Text(stringResource(R.string.save)) }
        },
    ) {
        if (form == null) return@ColumnPage
        OutlinedTextField(
            value = form.name,
            onValueChange = { edited = form.copy(name = it.take(PlanFile.LONGEST_NAME)) },
            label = { Text(stringResource(R.string.workplace_name)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
            modifier = Modifier.fillMaxWidth(),
        )
        LocationCard(form, viewModel, onOpenMap = { showMap = true }) { found ->
            // Read again: the name may have changed while the phone was looking for its position.
            edited = edited?.copy(
                latitude = found.latitude,
                longitude = found.longitude,
                accuracyMeters = found.accuracyMeters,
                measuredAtMillis = System.currentTimeMillis(),
            )
        }
        pay?.let { settings ->
            PlainCard {
                Text(stringResource(R.string.pay), style = MaterialTheme.typography.titleMedium)
                RateField(
                    text = form.rate,
                    onChange = { edited = form.copy(rate = it) },
                    currency = settings.currency,
                    whenEmpty = settings.hourlyRate?.let {
                        stringResource(R.string.rate_usual, formats.money(it, settings.currency))
                    } ?: stringResource(R.string.rate_not_set),
                )
                val before = original?.rate.orEmpty()
                val hadRate = before.isNotBlank() || settings.hourlyRate != null
                if (id != null && hadRate && form.rate != before) {
                    KeepEarlierPay(keepEarlierPay) { keepEarlierPay = it }
                }
            }
        }
        RadiusCard(form.radiusMeters) { edited = form.copy(radiusMeters = it) }
        RowGroup(
            listOf(
                GroupRow(
                    title = stringResource(R.string.include_in_tracking),
                    detail = stringResource(R.string.include_in_tracking_text),
                    checked = form.enabled,
                    onClick = { edited = form.copy(enabled = !form.enabled) },
                ),
            ),
        )
    }

    if (askDelete && id != null) {
        ConfirmDialog(
            title = stringResource(R.string.delete_workplace_title, original?.name.orEmpty()),
            text = stringResource(R.string.delete_workplace_text),
            confirmLabel = stringResource(R.string.delete),
            onConfirm = {
                viewModel.delete(id)
                onClose()
            },
            onDismiss = { askDelete = false },
        )
    }
}

private enum class LocationProblem { NO_PERMISSION, APPROXIMATE, OFF, NOT_FOUND, INACCURATE }

@Composable
private fun LocationCard(
    form: WorkplaceForm,
    viewModel: WorkplaceEditorViewModel,
    onOpenMap: () -> Unit,
    onFound: (LocationFix.Found) -> Unit,
) {
    val context = LocalContext.current
    val measuring by viewModel.measuring.collectAsStateWithLifecycle()
    var problem by rememberSaveable { mutableStateOf<LocationProblem?>(null) }
    var badAccuracy by rememberSaveable { mutableIntStateOf(0) }

    fun measure() {
        problem = null
        viewModel.measure { fix ->
            problem = when (fix) {
                is LocationFix.Found ->
                    if (fix.accuracyMeters > WORST_USABLE_ACCURACY) {
                        badAccuracy = fix.accuracyMeters
                        LocationProblem.INACCURATE
                    } else {
                        onFound(fix)
                        null
                    }

                LocationFix.NoPermission -> LocationProblem.NO_PERMISSION
                LocationFix.OnlyApproximate -> LocationProblem.APPROXIMATE
                LocationFix.LocationOff -> LocationProblem.OFF
                LocationFix.NotFound -> LocationProblem.NOT_FOUND
            }
        }
    }

    val permission = rememberPermissionRequest(
        Manifest.permission.ACCESS_FINE_LOCATION,
        Manifest.permission.ACCESS_COARSE_LOCATION,
        onAnswer = ::measure,
    )

    PlainCard {
        Text(stringResource(R.string.location), style = MaterialTheme.typography.titleMedium)
        if (form.latitude != null && form.longitude != null) {
            Text(
                "%.5f, %.5f".format(Locale.ROOT, form.latitude, form.longitude),
                style = MaterialTheme.typography.figures,
            )
            form.accuracyMeters?.let {
                Text(
                    stringResource(R.string.location_accuracy, it),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        } else {
            Text(
                stringResource(R.string.location_missing),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        // measure() reports a missing permission without asking for it. The explanation comes
        // first, and Android's own dialog only after a tap on it.
        val content: @Composable () -> Unit = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (measuring) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                } else {
                    Icon(painterResource(R.drawable.ic_my_location), contentDescription = null)
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    stringResource(
                        when {
                            measuring -> R.string.measuring
                            form.latitude == null -> R.string.use_current_location
                            else -> R.string.update_to_current_location
                        },
                    ),
                )
            }
        }
        if (form.latitude == null) {
            Button(::measure, enabled = !measuring) { content() }
        } else {
            OutlinedButton(::measure, enabled = !measuring) { content() }
        }
        OutlinedButton(onOpenMap, enabled = !measuring) {
            Icon(painterResource(R.drawable.ic_map), contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.map_pick))
        }
        Text(
            stringResource(R.string.map_privacy),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    val allow = CardAction(
        stringResource(if (permission.opensSettings) R.string.open_settings else R.string.go_on),
        permission.launch,
    )
    val notNow = CardAction(stringResource(R.string.action_not_now)) { problem = null }
    val again = CardAction(stringResource(R.string.try_again), ::measure)
    when (problem) {
        null -> Unit
        LocationProblem.NO_PERMISSION -> NoticeCard(
            title = stringResource(R.string.why_location),
            text = stringResource(R.string.why_location_text),
            icon = R.drawable.ic_location_on,
            primary = allow,
            secondary = notNow,
        )

        LocationProblem.APPROXIMATE -> NoticeCard(
            title = stringResource(R.string.precise_needed),
            text = stringResource(R.string.precise_needed_text),
            icon = R.drawable.ic_location_on,
            primary = allow,
            secondary = notNow,
        )

        LocationProblem.OFF -> NoticeCard(
            title = stringResource(R.string.location_is_off),
            text = stringResource(R.string.location_is_off_text),
            tone = NoticeTone.ATTENTION,
            icon = R.drawable.ic_location_off,
            primary = CardAction(stringResource(R.string.open_settings)) {
                context.openSafely(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
            },
            secondary = again,
        )

        LocationProblem.NOT_FOUND -> NoticeCard(
            title = stringResource(R.string.location_not_found),
            text = stringResource(R.string.location_not_found_text),
            tone = NoticeTone.ATTENTION,
            icon = R.drawable.ic_warning,
            primary = again,
        )

        LocationProblem.INACCURATE -> NoticeCard(
            title = stringResource(R.string.location_inaccurate),
            text = stringResource(R.string.location_inaccurate_text, badAccuracy),
            tone = NoticeTone.ATTENTION,
            icon = R.drawable.ic_warning,
            primary = again,
        )
    }
}

@Composable
private fun RadiusCard(radiusMeters: Int, onChange: (Int) -> Unit) {
    PlainCard {
        val label = stringResource(R.string.radius)
        Text(label, style = MaterialTheme.typography.titleMedium)
        Text(
            stringResource(R.string.meters, radiusMeters),
            style = MaterialTheme.typography.figures,
        )
        val slider = rememberSliderState(radiusMeters.toFloat(), trackRange = RADIUS_RANGE)
        LaunchedEffect(radiusMeters) { slider.value = radiusMeters.toFloat() }
        Slider(
            state = slider,
            onValueChange = { onChange((it / RADIUS_STEP).roundToInt() * RADIUS_STEP) },
            modifier = Modifier.semantics { contentDescription = label },
        )
        Text(
            stringResource(R.string.radius_text),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
