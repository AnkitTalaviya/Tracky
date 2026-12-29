package com.shifttracker.app.ui.schedule

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.shifttracker.app.AppContainer
import com.shifttracker.app.R
import com.shifttracker.app.share.CalendarChoice
import com.shifttracker.app.share.SharedCalendar
import com.shifttracker.app.share.Sharing
import com.shifttracker.app.ui.common.CardAction
import com.shifttracker.app.ui.common.ColumnPage
import com.shifttracker.app.ui.common.ConfirmDialog
import com.shifttracker.app.ui.common.DropdownField
import com.shifttracker.app.ui.common.GroupRow
import com.shifttracker.app.ui.common.NoticeCard
import com.shifttracker.app.ui.common.NoticeTone
import com.shifttracker.app.ui.common.PlainCard
import com.shifttracker.app.ui.common.RowGroup
import com.shifttracker.app.ui.common.appViewModel
import com.shifttracker.app.ui.common.rememberPermissionRequest
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ShareState(
    val sharing: Sharing?,
    val isPaused: Boolean,
    /** Null without access to the phone's calendars. */
    val calendars: List<CalendarChoice>?,
)

class ShareViewModel(private val app: AppContainer) : ViewModel() {
    val state = combine(app.settings.sharing, app.shared.view, app.shared.choices) { sharing, view, calendars ->
        ShareState(sharing, view.isPaused, calendars)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    suspend fun ownerOf(name: String, calendar: CalendarChoice) = app.shared.ownerOf(name, calendar.id)

    fun start(calendar: CalendarChoice, name: String, ownerId: String?) {
        app.scope.launch { app.shared.start(calendar, name, ownerId) }
    }

    fun stop() {
        app.scope.launch { app.shared.stop() }
    }

    fun refresh() {
        app.scope.launch { app.shared.refresh() }
    }
}

/** It is repeated in front of every shift in the calendar. */
private const val LONGEST_SHARED_NAME = 50

/** Sets up a calendar shared with a co-worker, in which both see each other's shifts. */
@Composable
fun ShareScreen(onClose: () -> Unit, viewModel: ShareViewModel = appViewModel(::ShareViewModel)) {
    val current by viewModel.state.collectAsStateWithLifecycle()
    val permission = rememberPermissionRequest(*SharedCalendar.PERMISSIONS) { viewModel.refresh() }
    ColumnPage(title = stringResource(R.string.share_schedule), onBack = onClose) {
        val state = current ?: return@ColumnPage
        if (state.sharing != null) {
            Connected(state.sharing, state.isPaused, state.calendars != null, permission.launch, viewModel::stop)
            return@ColumnPage
        }
        Text(stringResource(R.string.share_intro), style = MaterialTheme.typography.bodyLarge)
        PlainCard {
            Text(stringResource(R.string.share_step_create), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.share_step_create_text), style = MaterialTheme.typography.bodyMedium)
        }
        PlainCard {
            Text(stringResource(R.string.share_step_choose), style = MaterialTheme.typography.titleMedium)
            when {
                state.calendars == null -> {
                    Text(stringResource(R.string.share_access_text), style = MaterialTheme.typography.bodyMedium)
                    Button(permission.launch) { Text(stringResource(R.string.share_allow)) }
                }

                state.calendars.isEmpty() -> {
                    Text(stringResource(R.string.share_none_found), style = MaterialTheme.typography.bodyMedium)
                    TextButton(viewModel::refresh) { Text(stringResource(R.string.share_look_again)) }
                }

                else -> ConnectForm(state.calendars, viewModel)
            }
        }
        Text(
            stringResource(R.string.share_privacy),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ConnectForm(calendars: List<CalendarChoice>, viewModel: ShareViewModel) {
    var chosen by rememberSaveable { mutableStateOf<Long?>(null) }
    var typed by rememberSaveable { mutableStateOf("") }
    /** Somebody in the calendar already has this name. */
    var earlierOwner by remember { mutableStateOf<String?>(null) }
    var isBusy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val calendar = calendars.firstOrNull { it.id == chosen } ?: calendars.singleOrNull()
    // The dot separates the name from the workplace in the calendar.
    val name = typed.replace("·", " ").trim()
    val choose = stringResource(R.string.share_choose)

    DropdownField(
        label = stringResource(R.string.share_calendar),
        options = calendars,
        selected = calendar,
        text = { option: CalendarChoice? -> option?.name ?: choose },
        onSelect = { chosen = it?.id },
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = typed,
        onValueChange = { typed = it.take(LONGEST_SHARED_NAME) },
        label = { Text(stringResource(R.string.share_your_name)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
        modifier = Modifier.fillMaxWidth(),
    )
    Button(
        enabled = calendar != null && name.isNotEmpty() && !isBusy,
        onClick = {
            if (calendar == null) return@Button
            isBusy = true
            scope.launch {
                val owner = viewModel.ownerOf(name, calendar)
                if (owner == null) viewModel.start(calendar, name, null) else earlierOwner = owner
                isBusy = false
            }
        },
    ) { Text(stringResource(R.string.share_start)) }

    earlierOwner?.let { owner ->
        ConfirmDialog(
            title = stringResource(R.string.share_same_name, name),
            text = stringResource(R.string.share_same_name_text),
            confirmLabel = stringResource(R.string.share_same_name_me),
            onConfirm = { calendar?.let { viewModel.start(it, name, owner) } },
            onDismiss = { earlierOwner = null },
            dismissLabel = stringResource(R.string.share_same_name_other),
        )
    }
}

@Composable
private fun Connected(
    sharing: Sharing,
    isPaused: Boolean,
    hasAccess: Boolean,
    onAllow: () -> Unit,
    onStop: () -> Unit,
) {
    var askStop by rememberSaveable { mutableStateOf(false) }
    if (isPaused) {
        NoticeCard(
            title = stringResource(R.string.share_paused),
            text = stringResource(
                if (hasAccess) R.string.share_paused_calendar else R.string.share_paused_access,
            ),
            tone = NoticeTone.PROBLEM,
            icon = R.drawable.ic_warning,
            primary = if (hasAccess) null else CardAction(stringResource(R.string.share_allow), onAllow),
        )
    } else {
        NoticeCard(
            title = stringResource(R.string.share_on),
            text = stringResource(R.string.share_on_text),
            icon = R.drawable.ic_check_circle,
        )
    }
    RowGroup(
        listOf(
            GroupRow(stringResource(R.string.share_calendar), value = sharing.calendarName),
            GroupRow(stringResource(R.string.share_your_name), value = sharing.name),
            GroupRow(
                stringResource(R.string.share_stop),
                stringResource(R.string.share_stop_summary),
                isDestructive = true,
                onClick = { askStop = true },
            ),
        ),
    )
    Text(
        stringResource(R.string.share_privacy),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (askStop) {
        ConfirmDialog(
            title = stringResource(R.string.share_stop_title),
            text = stringResource(R.string.share_stop_text),
            confirmLabel = stringResource(R.string.share_stop),
            onConfirm = onStop,
            onDismiss = { askStop = false },
        )
    }
}
