package com.shifttracker.app.ui.schedule

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.shifttracker.app.AppContainer
import com.shifttracker.app.R
import com.shifttracker.app.domain.Occurrence
import com.shifttracker.app.domain.ScheduleCalendar
import com.shifttracker.app.export.dayOffLabel
import com.shifttracker.app.model.DayOff
import com.shifttracker.app.model.PlannedShift
import com.shifttracker.app.model.ReminderKind
import com.shifttracker.app.model.Schedule
import com.shifttracker.app.model.Workplace
import com.shifttracker.app.plans.PlanFile
import com.shifttracker.app.ui.common.Clash
import com.shifttracker.app.ui.common.ClashDialog
import com.shifttracker.app.ui.common.ColumnPage
import com.shifttracker.app.ui.common.DropdownField
import com.shifttracker.app.ui.common.LocalFormats
import com.shifttracker.app.ui.common.PeriodHeader
import com.shifttracker.app.ui.common.PlainCard
import com.shifttracker.app.ui.common.TimeField
import com.shifttracker.app.ui.common.appViewModel
import com.shifttracker.app.ui.common.guardedBack
import com.shifttracker.app.ui.common.jsonSaver
import com.shifttracker.app.ui.common.rememberNow
import com.shifttracker.app.ui.history.ReminderCard
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

@Serializable
private data class ShiftsForm(
    /** Counted from 1970. */
    val days: Set<Long>,
    val workplaceId: Long? = null,
    /** Until then, the only workplace applies if there is just one. */
    val isWorkplaceChosen: Boolean = false,
    val startMinute: Int = 9 * 60,
    val endMinute: Int = 17 * 60,
    val reminderMinutes: Int? = 60,
    val reminderKind: ReminderKind = ReminderKind.NOTIFICATION,
    val notes: String = "",
) {
    val start: LocalTime get() = LocalTime.of(startMinute / 60, startMinute % 60)
    val end: LocalTime get() = LocalTime.of(endMinute / 60, endMinute % 60)

    fun toPlans(workplaceId: Long?): List<PlannedShift> = days.sorted().map {
        PlannedShift(
            workplaceId = workplaceId,
            date = LocalDate.ofEpochDay(it),
            startTime = start,
            endTime = end,
            notes = notes.trim(),
            reminderMinutes = reminderMinutes,
            reminderKind = reminderKind,
        )
    }
}

data class AddShiftsState(
    val workplaces: List<Workplace>,
    val schedules: List<Schedule>,
    val planned: List<PlannedShift>,
    val daysOff: Map<LocalDate, DayOff>,
)

class AddShiftsViewModel(private val app: AppContainer) : ViewModel() {
    val state = combine(
        app.workplaces.all,
        app.workplaces.allSchedules,
        app.plans.all,
        app.daysOff.all,
    ) { workplaces, schedules, planned, daysOff ->
        AddShiftsState(workplaces, schedules, planned, daysOff.associateBy { it.date })
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** At most one for each of the new shifts. */
    suspend fun clashesOf(shifts: List<PlannedShift>): List<Clash> {
        val schedules = app.database.weeklyShifts()
        val planned = app.database.plannedShifts().all()
        val names = app.database.workplaces().all().associate { it.id to it.name }
        return shifts.mapNotNull { shift ->
            ScheduleCalendar.clashOf(shift, schedules, planned, ZoneId.systemDefault())
                ?.let { Clash(it, names[it.workplaceId]) }
        }
    }

    fun save(shifts: List<PlannedShift>) {
        app.scope.launch { app.plans.addAll(shifts) }
    }
}

/**
 * Adds a shift with the same hours on as many days as the user taps.
 *
 * @param day chosen from the start, if the user came from a certain day.
 * @param month the first one to show.
 */
@Composable
fun AddShiftsScreen(
    day: LocalDate?,
    month: LocalDate,
    onRepeat: () -> Unit,
    onClose: () -> Unit,
    viewModel: AddShiftsViewModel = appViewModel(::AddShiftsViewModel),
) {
    val formats = LocalFormats.current
    val now by rememberNow()
    val today = LocalDate.now()
    val zone = ZoneId.systemDefault()
    val current by viewModel.state.collectAsStateWithLifecycle()
    val original = remember { ShiftsForm(setOfNotNull(day?.toEpochDay())) }
    var form by rememberSaveable(stateSaver = jsonSaver()) { mutableStateOf(original) }
    var monthStart by rememberSaveable { mutableLongStateOf(month.withDayOfMonth(1).toEpochDay()) }
    var clashes by remember { mutableStateOf(emptyList<Clash>()) }
    var checking by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    val places = current?.workplaces.orEmpty()
    val workplaceId = if (form.isWorkplaceChosen) form.workplaceId else places.singleOrNull()?.id
    val shifts = form.toPlans(workplaceId)

    fun save() {
        viewModel.save(shifts)
        onClose()
    }

    ColumnPage(
        title = stringResource(R.string.add_shifts),
        onBack = guardedBack(form != original, onClose),
        actions = {
            TextButton(
                enabled = current != null && shifts.isNotEmpty() && !checking,
                onClick = {
                    checking = true
                    scope.launch {
                        val found = viewModel.clashesOf(shifts)
                        if (found.isEmpty()) save() else clashes = found
                        checking = false
                    }
                },
            ) { Text(stringResource(R.string.save)) }
        },
    ) {
        val state = current ?: return@ColumnPage
        PlainCard {
            Text(stringResource(R.string.choose_days), style = MaterialTheme.typography.titleMedium)
            val first = LocalDate.ofEpochDay(monthStart)
            PeriodHeader(
                title = formats.month(first),
                onEarlier = if (first > today) ({ monthStart = first.minusMonths(1).toEpochDay() }) else null,
                onLater = { monthStart = first.plusMonths(1).toEpochDay() },
            )
            val existing = remember(state, first) {
                ScheduleCalendar.between(
                    state.schedules, state.planned, first, first.plusMonths(1).minusDays(1), zone,
                ).groupBy { it.date }
            }
            DayPicker(first, today, form.days, existing, state.daysOff) { tapped ->
                val number = tapped.toEpochDay()
                form = form.copy(days = if (number in form.days) form.days - number else form.days + number)
            }
            Text(
                pluralStringResource(R.plurals.days_chosen, form.days.size, form.days.size),
                style = MaterialTheme.typography.titleMedium,
                color = if (form.days.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant
                else MaterialTheme.colorScheme.primary,
            )
            if (existing.isNotEmpty()) {
                Text(
                    stringResource(R.string.days_marked),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        PlainCard {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TimeField(stringResource(R.string.start), form.start, {
                    form = form.copy(startMinute = it.hour * 60 + it.minute)
                }, Modifier.weight(1f))
                TimeField(stringResource(R.string.end), form.end, {
                    form = form.copy(endMinute = it.hour * 60 + it.minute)
                }, Modifier.weight(1f))
            }
            val overnight = form.end <= form.start
            val length = Duration.between(form.start, form.end).let { if (overnight) it.plusDays(1) else it }
            val text = stringResource(R.string.duration_is, formats.duration(length))
            Text(
                if (overnight) stringResource(R.string.ends_next_day, text) else text,
                style = MaterialTheme.typography.bodyMedium,
            )
            val none = stringResource(R.string.no_workplace)
            DropdownField(
                label = stringResource(R.string.workplace),
                options = places.map { it.id } + null,
                selected = workplaceId,
                text = { chosen -> places.firstOrNull { it.id == chosen }?.name ?: none },
                onSelect = { form = form.copy(workplaceId = it, isWorkplaceChosen = true) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        TextButton(onRepeat) { Text(stringResource(R.string.weekly_instead)) }
        ReminderCard(
            minutes = form.reminderMinutes,
            kind = form.reminderKind,
            // With several days there are several times, so none is named.
            start = shifts.singleOrNull()?.let { ScheduleCalendar.occurrence(it, zone).start },
            zone = zone,
            now = now,
            onMinutesChange = { form = form.copy(reminderMinutes = it) },
            onKindChange = { form = form.copy(reminderKind = it) },
        )
        OutlinedTextField(
            value = form.notes,
            onValueChange = { form = form.copy(notes = it.take(PlanFile.LONGEST_NOTE)) },
            label = { Text(stringResource(R.string.notes)) },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            minLines = 2,
            modifier = Modifier.fillMaxWidth(),
        )
    }

    if (clashes.isNotEmpty()) {
        ClashDialog(
            clashes,
            onSaveAnyway = {
                clashes = emptyList()
                save()
            },
            onDismiss = { clashes = emptyList() },
        )
    }
}

/** A month in which any number of days can be switched on and off. */
@Composable
private fun DayPicker(
    firstDay: LocalDate,
    today: LocalDate,
    chosen: Set<Long>,
    existing: Map<LocalDate, List<Occurrence>>,
    daysOff: Map<LocalDate, DayOff>,
    onToggle: (LocalDate) -> Unit,
) {
    val formats = LocalFormats.current
    val scheme = MaterialTheme.colorScheme
    val blanks = formats.weekdays.indexOf(firstDay.dayOfWeek)
    val cells = List(blanks) { null } + (0L until firstDay.lengthOfMonth()).map(firstDay::plusDays)
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp)) {
        formats.weekdays.forEach { weekday ->
            Text(
                formats.weekday(weekday),
                Modifier
                    .weight(1f)
                    .clearAndSetSemantics {},
                style = MaterialTheme.typography.labelMedium,
                color = scheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 1,
            )
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        cells.chunked(7).forEach { week ->
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp)) {
                week.forEach { day ->
                    if (day == null) {
                        Box(Modifier.weight(1f))
                        return@forEach
                    }
                    val isChosen = day.toEpochDay() in chosen
                    val isOver = day < today
                    val shifts = existing[day].orEmpty()
                    val dayOff = daysOff[day]?.let { stringResource(dayOffLabel(it.kind)) }
                    val spoken = (
                        listOfNotNull(formats.day(day), dayOff) +
                            shifts.map { formats.timeRange(it.startTime, it.endTime) }
                        ).joinToString()
                    val shape = MaterialTheme.shapes.small
                    val (background, content) = when {
                        isChosen -> scheme.primary to scheme.onPrimary
                        isOver -> Color.Transparent to scheme.onSurface.copy(alpha = 0.38f)
                        dayOff != null -> scheme.tertiaryContainer to scheme.onTertiaryContainer
                        shifts.isNotEmpty() -> scheme.secondaryContainer to scheme.onSecondaryContainer
                        else -> Color.Transparent to scheme.onSurface
                    }
                    Box(
                        Modifier
                            .weight(1f)
                            .heightIn(min = 44.dp)
                            .clip(shape)
                            .background(background)
                            .then(if (day == today) Modifier.border(1.dp, scheme.outline, shape) else Modifier)
                            .toggleable(isChosen, enabled = !isOver, role = Role.Checkbox) { onToggle(day) }
                            .semantics { contentDescription = spoken },
                        Alignment.Center,
                    ) {
                        Text(
                            day.dayOfMonth.toString(),
                            Modifier.clearAndSetSemantics {},
                            color = content,
                            fontWeight = if (isChosen || day == today) FontWeight.Bold else FontWeight.Normal,
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                }
                repeat(7 - week.size) { Box(Modifier.weight(1f)) }
            }
        }
    }
}
