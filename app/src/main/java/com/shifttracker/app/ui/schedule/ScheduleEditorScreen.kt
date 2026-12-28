package com.shifttracker.app.ui.schedule

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.shifttracker.app.AppContainer
import com.shifttracker.app.R
import com.shifttracker.app.format.Formats
import com.shifttracker.app.model.Schedule
import com.shifttracker.app.model.Workplace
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
import java.time.Duration
import java.time.LocalTime

@Serializable
private data class ScheduleForm(
    val workplaceId: Long? = null,
    val days: Set<DayOfWeek> = DayOfWeek.entries.toSet() - DayOfWeek.SATURDAY - DayOfWeek.SUNDAY,
    val startMinute: Int = 9 * 60,
    val endMinute: Int = 17 * 60,
    val windowBefore: Int = Schedule.DEFAULT_WINDOW_BEFORE_MINUTES,
    val windowAfter: Int? = null,
) {
    fun toSchedule(id: Long, workplaceId: Long) = Schedule(
        id = id,
        workplaceId = workplaceId,
        days = days,
        startTime = timeOf(startMinute),
        endTime = timeOf(endMinute),
        windowBeforeMinutes = windowBefore,
        windowAfterMinutes = windowAfter,
    )
}

private fun timeOf(minute: Int): LocalTime = LocalTime.of(minute / 60, minute % 60)
private fun minuteOf(time: LocalTime): Int = time.hour * 60 + time.minute

class ScheduleEditorViewModel(private val app: AppContainer) : ViewModel() {
    val workplaces = app.workplaces.all
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    suspend fun load(id: Long): Schedule? = app.workplaces.schedule(id)

    fun save(schedule: Schedule) {
        app.scope.launch { app.workplaces.saveSchedule(schedule) }
    }

    fun delete(id: Long) {
        app.scope.launch { app.workplaces.deleteSchedule(id) }
    }
}

private val BEFORE_CHOICES = listOf(0, 15, 30, 60, 90, 120, 180, 240)
private val AFTER_CHOICES = listOf(15, 30, 60, 120, 240, null)

@Composable
fun ScheduleEditorScreen(
    id: Long?,
    onClose: () -> Unit,
    viewModel: ScheduleEditorViewModel = appViewModel(::ScheduleEditorViewModel),
) {
    val workplaces by viewModel.workplaces.collectAsStateWithLifecycle()
    var original by rememberSaveable(stateSaver = jsonSaver()) {
        mutableStateOf(if (id == null) ScheduleForm() else null)
    }
    var edited by rememberSaveable(stateSaver = jsonSaver()) {
        mutableStateOf<ScheduleForm?>(original)
    }
    LaunchedEffect(id) {
        if (id == null || original != null) return@LaunchedEffect
        val schedule = viewModel.load(id) ?: return@LaunchedEffect onClose()
        val form = ScheduleForm(
            workplaceId = schedule.workplaceId,
            days = schedule.days,
            startMinute = minuteOf(schedule.startTime),
            endMinute = minuteOf(schedule.endTime),
            windowBefore = schedule.windowBeforeMinutes,
            windowAfter = schedule.windowAfterMinutes,
        )
        original = form
        edited = form
    }

    var askDelete by rememberSaveable { mutableStateOf(false) }
    val form = edited
    val places = workplaces.orEmpty()
    val workplaceId = form?.workplaceId ?: places.firstOrNull()?.id
    val back = guardedBack(edited != original, onClose)
    val title = if (id == null) R.string.add_schedule else R.string.edit_schedule

    ColumnPage(
        title = stringResource(title),
        onBack = back,
        actions = {
            if (id != null) {
                IconButton({ askDelete = true }) {
                    Icon(
                        painterResource(R.drawable.ic_delete),
                        stringResource(R.string.delete_schedule),
                    )
                }
            }
            TextButton(
                enabled = form != null && workplaceId != null && form.days.isNotEmpty(),
                onClick = {
                    if (form != null && workplaceId != null) {
                        viewModel.save(form.toSchedule(id ?: 0, workplaceId))
                        onClose()
                    }
                },
            ) { Text(stringResource(R.string.save)) }
        },
    ) {
        if (form == null || workplaceId == null) return@ColumnPage
        DropdownField(
            label = stringResource(R.string.workplace),
            options = places,
            selected = places.firstOrNull { it.id == workplaceId },
            text = { place: Workplace? -> place?.name.orEmpty() },
            onSelect = { edited = form.copy(workplaceId = it?.id) },
            modifier = Modifier.fillMaxWidth(),
        )
        val schedule = form.toSchedule(id ?: 0, workplaceId)
        WhenCard(form, schedule) { edited = it }
        WindowCard(form, schedule) { edited = it }
    }

    if (askDelete && id != null) {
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
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            formats.weekdays.forEach { day ->
                val selected = day in form.days
                val name = formats.weekdayInFull(day)
                FilterChip(
                    selected = selected,
                    onClick = {
                        onChange(
                            form.copy(days = if (selected) form.days - day else form.days + day),
                        )
                    },
                    label = {
                        Text(
                            formats.weekday(day),
                            Modifier.semantics { contentDescription = name },
                        )
                    },
                )
            }
        }
        if (form.days.isEmpty()) {
            Text(
                stringResource(R.string.pick_a_day),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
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
    }
}

@Composable
private fun WindowCard(form: ScheduleForm, schedule: Schedule, onChange: (ScheduleForm) -> Unit) {
    val formats = LocalFormats.current
    val atStart = stringResource(R.string.window_at_start)
    val untilEnd = stringResource(R.string.window_until_end)
    PlainCard {
        Text(stringResource(R.string.window), style = MaterialTheme.typography.titleMedium)
        Text(
            stringResource(R.string.window_text),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        DropdownField(
            label = stringResource(R.string.window_opens),
            options = BEFORE_CHOICES,
            selected = form.windowBefore,
            text = { minutes ->
                if (minutes == 0) atStart
                else stringResource(R.string.window_before, minutesText(formats, minutes))
            },
            onSelect = { onChange(form.copy(windowBefore = it)) },
            modifier = Modifier.fillMaxWidth(),
        )
        DropdownField(
            label = stringResource(R.string.window_closes),
            options = AFTER_CHOICES,
            selected = form.windowAfter,
            text = { minutes ->
                if (minutes == null) untilEnd
                else stringResource(R.string.window_after, minutesText(formats, minutes))
            },
            onSelect = { onChange(form.copy(windowAfter = it)) },
            modifier = Modifier.fillMaxWidth(),
        )
        Text(autoStartWindow(schedule, formats), style = MaterialTheme.typography.bodyMedium)
    }
}

private fun minutesText(formats: Formats, minutes: Int): String =
    formats.duration(Duration.ofMinutes(minutes.toLong()))
