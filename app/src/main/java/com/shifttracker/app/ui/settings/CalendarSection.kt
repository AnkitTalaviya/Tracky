package com.shifttracker.app.ui.settings

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.shifttracker.app.AppContainer
import com.shifttracker.app.R
import com.shifttracker.app.share.CalendarChoice
import com.shifttracker.app.share.OwnCalendar
import com.shifttracker.app.share.SharedCalendar
import com.shifttracker.app.ui.common.ChoiceDialog
import com.shifttracker.app.ui.common.GroupRow
import com.shifttracker.app.ui.common.RowGroup
import com.shifttracker.app.ui.common.SectionTitle
import com.shifttracker.app.ui.common.appViewModel
import com.shifttracker.app.ui.common.rememberPermissionRequest
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class CalendarState(val calendar: OwnCalendar?, val isPaused: Boolean)

class CalendarViewModel(private val app: AppContainer) : ViewModel() {
    val state = combine(app.settings.ownCalendar, app.shared.isOwnPaused, ::CalendarState)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), CalendarState(null, false))

    val hasAccess get() = app.shared.hasAccess

    suspend fun mainCalendars() = app.shared.mainCalendars()

    suspend fun start(calendar: CalendarChoice) = app.scope.async { app.shared.startOwn(calendar) }.await()

    suspend fun stop() = app.scope.async { app.shared.stopOwn() }.await()
}

/** A switch that also shows the schedule in the Google calendar the phone is signed in to. */
@Composable
fun CalendarSection(
    snackbar: SnackbarHostState,
    viewModel: CalendarViewModel = appViewModel(::CalendarViewModel),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current
    /** Several accounts are signed in, so the user has to say which one. */
    var choices by remember { mutableStateOf<List<CalendarChoice>?>(null) }

    fun start(calendar: CalendarChoice) {
        scope.launch {
            viewModel.start(calendar)
            snackbar.showSnackbar(resources.getString(R.string.own_calendar_started, calendar.account))
        }
    }

    fun choose() {
        scope.launch {
            val found = viewModel.mainCalendars()
            when {
                found == null -> snackbar.showSnackbar(resources.getString(R.string.own_calendar_no_access))
                found.isEmpty() -> snackbar.showSnackbar(resources.getString(R.string.own_calendar_none))
                found.size == 1 -> start(found.single())
                else -> choices = found
            }
        }
    }

    val permission = rememberPermissionRequest(*SharedCalendar.PERMISSIONS) { choose() }
    val calendar = state.calendar
    SectionTitle(stringResource(R.string.own_calendar_section))
    RowGroup(
        listOf(
            GroupRow(
                title = stringResource(R.string.own_calendar),
                detail = when {
                    calendar == null -> stringResource(R.string.own_calendar_off)
                    state.isPaused -> stringResource(R.string.own_calendar_paused)
                    else -> stringResource(R.string.own_calendar_on, calendar.account)
                },
                icon = R.drawable.ic_calendar_month,
                checked = calendar != null,
                isWarning = calendar != null && state.isPaused,
                onClick = {
                    when {
                        calendar != null -> scope.launch {
                            viewModel.stop()
                            snackbar.showSnackbar(resources.getString(R.string.own_calendar_stopped))
                        }

                        viewModel.hasAccess -> choose()
                        else -> permission.launch()
                    }
                },
            ),
        ),
    )
    choices?.let { found ->
        ChoiceDialog(
            title = stringResource(R.string.own_calendar_choose),
            options = found,
            selected = null,
            label = { it?.account.orEmpty() },
            onSelect = { it?.let(::start) },
            onDismiss = { choices = null },
        )
    }
}
