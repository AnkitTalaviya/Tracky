package com.shifttracker.app.ui.settings

import android.content.Intent
import android.provider.Settings
import androidx.compose.material3.SnackbarHostState
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.shifttracker.app.AppContainer
import com.shifttracker.app.BuildConfig
import com.shifttracker.app.R
import com.shifttracker.app.format.AppLanguage
import com.shifttracker.app.model.Appearance
import com.shifttracker.app.model.ArrivalAction
import com.shifttracker.app.model.DepartureAction
import com.shifttracker.app.model.TrackingSettings
import com.shifttracker.app.tracking.DeviceReadiness
import com.shifttracker.app.tracking.LocationAccess
import com.shifttracker.app.tracking.SyncReason
import com.shifttracker.app.tracking.TrackingStatus
import com.shifttracker.app.ui.Screen
import com.shifttracker.app.widget.ClockWidget
import com.shifttracker.app.ui.common.ChoiceDialog
import com.shifttracker.app.ui.common.ColumnPage
import com.shifttracker.app.ui.common.ConfirmDialog
import com.shifttracker.app.ui.common.GroupRow
import com.shifttracker.app.ui.common.LocalFormats
import com.shifttracker.app.ui.common.RowGroup
import com.shifttracker.app.ui.common.SectionTitle
import com.shifttracker.app.ui.common.appSettingsIntent
import com.shifttracker.app.ui.common.appViewModel
import com.shifttracker.app.ui.common.blockerText
import com.shifttracker.app.ui.common.openSafely
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Duration

data class SettingsState(
    val settings: TrackingSettings,
    val tracking: TrackingStatus,
    val appearance: Appearance,
)

class SettingsViewModel(private val app: AppContainer) : ViewModel() {
    val state = combine(
        app.settings.settings,
        app.trackingStatus.status,
        app.settings.appearance,
        ::SettingsState,
    ).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun setTracking(enabled: Boolean) = change {
        app.settings.setAutomaticTracking(enabled)
        app.trackingSync.sync(SyncReason.SETTINGS_CHANGED)
    }

    fun setArrivalAction(action: ArrivalAction) = change { app.settings.setArrivalAction(action) }

    fun setDepartureAction(action: DepartureAction) =
        change { app.settings.setDepartureAction(action) }

    fun setGraceMinutes(minutes: Int) = change { app.settings.setGraceMinutes(minutes) }

    fun setStayMinutes(minutes: Int) = change { app.settings.setStayMinutes(minutes) }

    fun setRoundingMinutes(minutes: Int) = change { app.settings.setRoundingMinutes(minutes) }

    fun setAppearance(appearance: Appearance) = change { app.settings.setAppearance(appearance) }

    suspend fun eraseEverything() = app.scope.async { app.eraser.eraseEverything() }.await()

    private fun change(action: suspend () -> Unit) {
        app.scope.launch { action() }
    }
}

private enum class SettingsDialog { ARRIVAL, STAY, DEPARTURE, GRACE, ROUNDING, APPEARANCE, LANGUAGE, ERASE }

@Composable
fun SettingsScreen(
    open: (Screen) -> Unit,
    viewModel: SettingsViewModel = appViewModel(::SettingsViewModel),
) {
    val current by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var dialog by rememberSaveable { mutableStateOf<SettingsDialog?>(null) }

    ColumnPage(
        title = stringResource(R.string.tab_settings),
        snackbar = snackbar,
        spacing = 0,
    ) {
        val state = current ?: return@ColumnPage
        SectionTitle(stringResource(R.string.appearance))
        RowGroup(
            listOfNotNull(
                GroupRow(
                    stringResource(R.string.appearance_colours),
                    icon = R.drawable.ic_contrast,
                    value = appearanceText(state.appearance),
                    onClick = { dialog = SettingsDialog.APPEARANCE },
                ),
                GroupRow(
                    stringResource(R.string.language),
                    icon = R.drawable.ic_language,
                    value = languageText(AppLanguage.chosen(LocalContext.current)),
                    onClick = { dialog = SettingsDialog.LANGUAGE },
                ).takeIf { AppLanguage.canChoose },
            ),
        )
        CalendarSection(snackbar)
        TrackingSection(state, viewModel, open) { dialog = it }
        PermissionSection(state.tracking.readiness)
        PaySection(open, snackbar)
        WidgetSection()
        DataSection(open) { dialog = SettingsDialog.ERASE }
        SectionTitle(stringResource(R.string.about))
        RowGroup(
            listOf(
                GroupRow(
                    stringResource(R.string.how_it_works),
                    icon = R.drawable.ic_help,
                    onClick = { open(Screen.HowItWorks) },
                ),
                GroupRow(
                    stringResource(R.string.tracking_log),
                    stringResource(R.string.tracking_log_summary),
                    R.drawable.ic_history,
                    onClick = { open(Screen.TrackingLog) },
                ),
                GroupRow(
                    stringResource(R.string.licences),
                    icon = R.drawable.ic_info,
                    onClick = { open(Screen.Licences) },
                ),
                GroupRow(stringResource(R.string.version), value = BuildConfig.VERSION_NAME),
            ),
        )
        SettingsDialogs(dialog, state, viewModel, snackbar) { dialog = null }
    }
}

@Composable
private fun TrackingSection(
    state: SettingsState,
    viewModel: SettingsViewModel,
    open: (Screen) -> Unit,
    onDialog: (SettingsDialog) -> Unit,
) {
    val settings = state.settings
    val blocker = state.tracking.blocker
    SectionTitle(stringResource(R.string.automatic_tracking))
    RowGroup(
        listOf(
            GroupRow(
                title = stringResource(R.string.automatic_tracking),
                detail = blocker?.let { blockerText(it) }
                    ?: stringResource(R.string.automatic_tracking_text),
                icon = R.drawable.ic_location_on,
                checked = settings.automaticTracking,
                isWarning = blocker != null,
                onClick = {
                    when {
                        settings.automaticTracking -> viewModel.setTracking(false)
                        // Permissions are missing. The setup explains and requests them.
                        state.tracking.readiness.blocker != null -> open(Screen.TrackingSetup)
                        else -> viewModel.setTracking(true)
                    }
                },
            ),
            GroupRow(
                title = stringResource(R.string.on_arrival),
                detail = arrivalText(settings.arrivalAction),
                icon = R.drawable.ic_play_arrow,
                onClick = { onDialog(SettingsDialog.ARRIVAL) },
            ),
            GroupRow(
                title = stringResource(R.string.minimum_stay),
                detail = stringResource(R.string.minimum_stay_text),
                icon = R.drawable.ic_timer,
                value = graceText(settings.stayMinutes),
                onClick = { onDialog(SettingsDialog.STAY) },
            ),
            GroupRow(
                title = stringResource(R.string.on_departure),
                detail = departureText(settings.departureAction),
                icon = R.drawable.ic_stop,
                onClick = { onDialog(SettingsDialog.DEPARTURE) },
            ),
            GroupRow(
                title = stringResource(R.string.grace_period),
                detail = stringResource(R.string.grace_period_text),
                icon = R.drawable.ic_timer,
                value = graceText(settings.graceMinutes),
                onClick = { onDialog(SettingsDialog.GRACE) },
            ),
            GroupRow(
                title = stringResource(R.string.rounding),
                detail = stringResource(R.string.rounding_text),
                icon = R.drawable.ic_history,
                value = roundingText(settings.roundingMinutes),
                onClick = { onDialog(SettingsDialog.ROUNDING) },
            ),
        ),
    )
}

@Composable
private fun PermissionSection(readiness: DeviceReadiness) {
    val context = LocalContext.current
    val hasLocation = readiness.locationAccess == LocationAccess.PRECISE &&
        readiness.backgroundLocation
    SectionTitle(stringResource(R.string.permissions))
    RowGroup(
        buildList {
            add(
                GroupRow(
                    title = stringResource(R.string.location_permission),
                    detail = stringResource(
                        when {
                            readiness.locationAccess == LocationAccess.NONE ->
                                R.string.location_none

                            readiness.locationAccess == LocationAccess.APPROXIMATE ->
                                R.string.location_approximate

                            !readiness.backgroundLocation -> R.string.location_foreground
                            else -> R.string.location_always
                        },
                    ),
                    icon = if (hasLocation) R.drawable.ic_location_on else R.drawable.ic_location_off,
                    isWarning = !hasLocation,
                    onClick = { context.openSafely(appSettingsIntent(context)) },
                ),
            )
            if (!readiness.locationEnabled) {
                add(
                    GroupRow(
                        title = stringResource(R.string.location_is_off),
                        detail = stringResource(R.string.location_is_off_text),
                        icon = R.drawable.ic_location_off,
                        isWarning = true,
                        onClick = {
                            context.openSafely(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                        },
                    ),
                )
            }
            add(
                GroupRow(
                    title = stringResource(R.string.notification_permission),
                    detail = stringResource(
                        if (readiness.notificationsAllowed) R.string.notifications_on
                        else R.string.notifications_off_text,
                    ),
                    icon = if (readiness.notificationsAllowed) {
                        R.drawable.ic_notifications
                    } else {
                        R.drawable.ic_notifications_off
                    },
                    isWarning = !readiness.notificationsAllowed,
                    onClick = {
                        context.openSafely(
                            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
                        )
                    },
                ),
            )
            if (readiness.backgroundRestricted) {
                add(
                    GroupRow(
                        title = stringResource(R.string.battery_restricted),
                        detail = stringResource(R.string.battery_restricted_text),
                        icon = R.drawable.ic_battery_alert,
                        isWarning = true,
                        onClick = { context.openSafely(appSettingsIntent(context)) },
                    ),
                )
            }
        },
    )
}

/** Android asks where to put it. Some home screens cannot do that. */
@Composable
private fun WidgetSection() {
    val context = LocalContext.current
    val manager = remember { AppWidgetManager.getInstance(context) }
    if (manager?.isRequestPinAppWidgetSupported != true) return
    SectionTitle(stringResource(R.string.widget))
    RowGroup(
        listOf(
            GroupRow(
                stringResource(R.string.widget_add),
                stringResource(R.string.widget_text),
                R.drawable.ic_add,
                onClick = {
                    manager.requestPinAppWidget(
                        ComponentName(context, ClockWidget::class.java),
                        null,
                        null,
                    )
                },
            ),
        ),
    )
}

@Composable
private fun DataSection(open: (Screen) -> Unit, onErase: () -> Unit) {
    SectionTitle(stringResource(R.string.your_data))
    RowGroup(
        listOf(
            GroupRow(
                stringResource(R.string.export_title),
                stringResource(R.string.export_summary),
                R.drawable.ic_share,
                onClick = { open(Screen.Export()) },
            ),
            GroupRow(
                stringResource(R.string.erase_all),
                stringResource(R.string.erase_all_summary),
                R.drawable.ic_delete,
                isDestructive = true,
                onClick = onErase,
            ),
        ),
    )
}

@Composable
private fun SettingsDialogs(
    dialog: SettingsDialog?,
    state: SettingsState,
    viewModel: SettingsViewModel,
    snackbar: SnackbarHostState,
    onDismiss: () -> Unit,
) {
    val settings = state.settings
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val erased = stringResource(R.string.erased)
    when (dialog) {
        null -> Unit
        SettingsDialog.ARRIVAL -> ChoiceDialog(
            title = stringResource(R.string.on_arrival),
            options = ArrivalAction.entries,
            selected = settings.arrivalAction,
            label = { arrivalText(it) },
            onSelect = viewModel::setArrivalAction,
            onDismiss = onDismiss,
        )

        SettingsDialog.DEPARTURE -> ChoiceDialog(
            title = stringResource(R.string.on_departure),
            options = DepartureAction.entries,
            selected = settings.departureAction,
            label = { departureText(it) },
            onSelect = viewModel::setDepartureAction,
            onDismiss = onDismiss,
        )

        SettingsDialog.GRACE -> ChoiceDialog(
            title = stringResource(R.string.grace_period),
            options = TrackingSettings.GRACE_CHOICES,
            selected = settings.graceMinutes,
            label = { graceText(it) },
            onSelect = viewModel::setGraceMinutes,
            onDismiss = onDismiss,
        )

        SettingsDialog.STAY -> ChoiceDialog(
            title = stringResource(R.string.minimum_stay),
            options = TrackingSettings.STAY_CHOICES,
            selected = settings.stayMinutes,
            label = { graceText(it) },
            onSelect = viewModel::setStayMinutes,
            onDismiss = onDismiss,
        )

        SettingsDialog.ROUNDING -> ChoiceDialog(
            title = stringResource(R.string.rounding),
            options = TrackingSettings.ROUNDING_CHOICES,
            selected = settings.roundingMinutes,
            label = { roundingText(it) },
            onSelect = viewModel::setRoundingMinutes,
            onDismiss = onDismiss,
        )

        SettingsDialog.APPEARANCE -> ChoiceDialog(
            title = stringResource(R.string.appearance_colours),
            options = Appearance.entries,
            selected = state.appearance,
            label = { appearanceText(it) },
            onSelect = viewModel::setAppearance,
            onDismiss = onDismiss,
        )

        SettingsDialog.LANGUAGE -> ChoiceDialog(
            title = stringResource(R.string.language),
            options = AppLanguage.entries,
            selected = AppLanguage.chosen(context),
            label = { languageText(it) },
            onSelect = { AppLanguage.choose(context, it) },
            onDismiss = onDismiss,
        )

        SettingsDialog.ERASE -> ConfirmDialog(
            title = stringResource(R.string.erase_title),
            text = stringResource(R.string.erase_text),
            confirmLabel = stringResource(R.string.erase_confirm),
            onConfirm = {
                scope.launch {
                    viewModel.eraseEverything()
                    snackbar.showSnackbar(erased)
                }
            },
            onDismiss = onDismiss,
        )
    }
}

@Composable
private fun appearanceText(appearance: Appearance): String = stringResource(
    when (appearance) {
        Appearance.SYSTEM -> R.string.appearance_system
        Appearance.LIGHT -> R.string.appearance_light
        Appearance.DARK -> R.string.appearance_dark
    },
)

@Composable
private fun languageText(language: AppLanguage): String =
    language.ownName ?: stringResource(R.string.appearance_system)

@Composable
private fun arrivalText(action: ArrivalAction): String = stringResource(
    when (action) {
        ArrivalAction.START_AUTOMATICALLY -> R.string.arrival_automatic
        ArrivalAction.ASK -> R.string.arrival_ask
    },
)

@Composable
private fun departureText(action: DepartureAction): String = stringResource(
    when (action) {
        DepartureAction.END_AUTOMATICALLY -> R.string.departure_automatic
        DepartureAction.ASK -> R.string.departure_ask
    },
)

@Composable
private fun roundingText(minutes: Int): String = when (minutes) {
    0 -> stringResource(R.string.rounding_exact)
    60 -> stringResource(R.string.rounding_hour)
    else -> LocalFormats.current.duration(Duration.ofMinutes(minutes.toLong()))
}

@Composable
private fun graceText(minutes: Int): String =
    if (minutes == 0) stringResource(R.string.no_grace)
    else LocalFormats.current.duration(Duration.ofMinutes(minutes.toLong()))
