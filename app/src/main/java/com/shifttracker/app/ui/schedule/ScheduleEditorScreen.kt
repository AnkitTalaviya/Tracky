package com.shifttracker.app.ui.schedule

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.shifttracker.app.AppContainer
import com.shifttracker.app.R
import com.shifttracker.app.model.Schedule
import com.shifttracker.app.model.Workplace
import com.shifttracker.app.ui.common.Clash
import com.shifttracker.app.ui.common.ClashDialog
import com.shifttracker.app.ui.common.ColumnPage
import com.shifttracker.app.ui.common.ConfirmDialog
import com.shifttracker.app.ui.common.DropdownField
import com.shifttracker.app.ui.common.LocalFormats
import com.shifttracker.app.ui.common.PlainCard
import com.shifttracker.app.ui.common.TimeField
import com.shifttracker.app.ui.common.appViewModel
import com.shifttracker.app.ui.common.guardedBack
import com.shifttracker.app.ui.common.jsonSaver
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime

@Serializable
private data class ScheduleForm(
    val workplaceId: Long? = null,
    val days: Set<DayOfWeek> = DayOfWeek.entries.toSet() - DayOfWeek.SATURDAY - DayOfWeek.SUNDAY,
    val startMinute: Int = 9 * 60,
    val endMinute: Int = 17 * 60,
    val lastDay: Long? = null,
) {
    /** Keeps what this form does not show, such as days taken out of the series. */
    fun applyTo(schedule: Schedule, workplaceId: Long) = schedule.copy(
        workplaceId = workplaceId,
        days = days,
        startTime = timeOf(startMinute),
        endTime = timeOf(endMinute),
        windowBeforeMinutes = Schedule.DEFAULT_WINDOW_BEFORE_MINUTES,
        windowAfterMinutes = null,
        lastDate = lastDay?.let(LocalDate::ofEpochDay),
    )
}

private fun timeOf(minute: Int): LocalTime = LocalTime.of(minute / 60, minute % 60)
private fun minuteOf(time: LocalTime): Int = time.hour * 60 + time.minute

class ScheduleEditorViewModel(private val app: AppContainer) : ViewModel() {
    val workplaces = app.workplaces.all
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    suspend fun load(id: Long): Schedule? = app.workplaces.schedule(id)

    suspend fun clashOf(schedule: Schedule): Clash? = app.workplaces.clashOf(schedule)?.let { shift ->
        Clash(shift, shift.workplaceId?.let { app.workplaces.workplace(it) }?.name)
    }

    fun save(schedule: Schedule) {
        app.scope.launch { app.workplaces.saveSchedule(schedule) }
    }

    fun delete(id: Long) {
        app.scope.launch { app.workplaces.deleteSchedule(id) }
    }
}

@Composable
fun ScheduleEditorScreen(
    id: Long,
    onClose: () -> Unit,
    viewModel: ScheduleEditorViewModel = appViewModel(::ScheduleEditorViewModel),
) {
    val workplaces by viewModel.workplaces.collectAsStateWithLifecycle()
    var original by rememberSaveable(stateSaver = jsonSaver()) {
        mutableStateOf<ScheduleForm?>(null)
    }
    var edited by rememberSaveable(stateSaver = jsonSaver()) {
        mutableStateOf<ScheduleForm?>(original)
    }
    var saved by remember { mutableStateOf<Schedule?>(null) }
    LaunchedEffect(id) {
        val schedule = viewModel.load(id) ?: return@LaunchedEffect onClose()
        saved = schedule
        if (original != null) return@LaunchedEffect
        val form = ScheduleForm(
            workplaceId = schedule.workplaceId,
            days = schedule.days,
            startMinute = minuteOf(schedule.startTime),
            endMinute = minuteOf(schedule.endTime),
            lastDay = schedule.lastDate?.toEpochDay(),
        )
        original = form
        edited = form
    }

    var askDelete by rememberSaveable { mutableStateOf(false) }
    val form = edited
    val places = workplaces.orEmpty()
    val workplaceId = form?.workplaceId ?: places.firstOrNull()?.id
    val back = guardedBack(edited != original, onClose)
    val schedule = saved?.let { old -> workplaceId?.let { form?.applyTo(old, it) } }

    val scope = rememberCoroutineScope()
    var clash by remember { mutableStateOf<Clash?>(null) }
    var checking by remember { mutableStateOf(false) }
    fun save() {
        if (schedule != null) {
            viewModel.save(schedule)
            onClose()
        }
    }

    ColumnPage(
        title = stringResource(R.string.edit_weekly),
        onBack = back,
        actions = {
            IconButton({ askDelete = true }) {
                Icon(painterResource(R.drawable.ic_delete), stringResource(R.string.delete_shift))
            }
            TextButton(
                enabled = schedule != null && schedule.days.isNotEmpty() && !checking,
                onClick = {
                    checking = true
                    scope.launch {
                        // Another workplace alone does not move the shift.
                        val sameTimes = original?.copy(workplaceId = null) == form?.copy(workplaceId = null)
                        val found = if (sameTimes) null else schedule?.let { viewModel.clashOf(it) }
                        if (found == null) {
                            save()
                        } else {
                            clash = found
                            checking = false
                        }
                    }
                },
            ) { Text(stringResource(R.string.save)) }
        },
    ) {
        if (form == null || schedule == null) return@ColumnPage
        DropdownField(
            label = stringResource(R.string.workplace),
            options = places,
            selected = places.firstOrNull { it.id == workplaceId },
            text = { place: Workplace? -> place?.name.orEmpty() },
            onSelect = { edited = form.copy(workplaceId = it?.id) },
            modifier = Modifier.fillMaxWidth(),
        )
        WhenCard(form, schedule) { edited = it }
    }

    clash?.let {
        ClashDialog(
            it,
            onSaveAnyway = {
                clash = null
                save()
            },
            onDismiss = { clash = null },
        )
    }
    if (askDelete) {
        ConfirmDialog(
            title = stringResource(R.string.delete_schedule_title),
            text = stringResource(R.string.delete_schedule_text),
            confirmLabel = stringResource(R.string.delete),
            onConfirm = {
                viewModel.delete(id)
                onClose()
            },
            onDismiss = { askDelete = false },
        )
    }
}

@Composable
private fun WhenCard(form: ScheduleForm, schedule: Schedule, onChange: (ScheduleForm) -> Unit) {
    val formats = LocalFormats.current
    PlainCard {
        Text(stringResource(R.string.workdays), style = MaterialTheme.typography.titleMedium)
        WeekdayChips(form.days) { onChange(form.copy(days = it)) }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TimeField(
                stringResource(R.string.start),
                schedule.startTime,
                { onChange(form.copy(startMinute = minuteOf(it))) },
                Modifier.weight(1f),
            )
            TimeField(
                stringResource(R.string.end),
                schedule.endTime,
                { onChange(form.copy(endMinute = minuteOf(it))) },
                Modifier.weight(1f),
            )
        }
        val duration = formats.duration(schedule.nominalDuration)
        Text(
            if (schedule.endsNextDay) stringResource(R.string.ends_next_day, duration) else duration,
            style = MaterialTheme.typography.bodyMedium,
        )
        RepeatUntilField(maxOf(schedule.firstDate ?: LocalDate.MIN, LocalDate.now()), schedule.lastDate) {
            onChange(form.copy(lastDay = it?.toEpochDay()))
        }
    }
}
