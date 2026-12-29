package com.shifttracker.app.ui.schedule

import com.shifttracker.app.ui.common.OptionDialog
import com.shifttracker.app.export.dayOffLabel
import com.shifttracker.app.model.DayOff
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.shifttracker.app.AppContainer
import com.shifttracker.app.R
import com.shifttracker.app.domain.CoworkerShift
import com.shifttracker.app.domain.Occurrence
import com.shifttracker.app.domain.Plans
import com.shifttracker.app.domain.ScheduleCalendar
import com.shifttracker.app.export.Period
import com.shifttracker.app.model.PlannedShift
import com.shifttracker.app.model.Schedule
import com.shifttracker.app.model.Workplace
import com.shifttracker.app.share.SharedView
import com.shifttracker.app.ui.Screen
import com.shifttracker.app.ui.Tab
import com.shifttracker.app.ui.common.CardAction
import com.shifttracker.app.ui.common.ColumnPage
import com.shifttracker.app.ui.common.EmptyState
import com.shifttracker.app.ui.common.LocalFormats
import com.shifttracker.app.ui.common.NoticeCard
import com.shifttracker.app.ui.common.NoticeTone
import com.shifttracker.app.ui.common.PeriodHeader
import com.shifttracker.app.ui.common.PlainCard
import com.shifttracker.app.ui.common.appViewModel
import com.shifttracker.app.ui.common.cardContainer
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class ScheduleState(
    val schedules: List<Schedule>,
    val planned: List<PlannedShift>,
    val workplaces: List<Workplace>,
    /** Single shifts that are over without anything having been recorded. */
    val unanswered: List<PlannedShift>,
    val shared: SharedView,
    val daysOff: Map<LocalDate, DayOff>,
) {
    val othersByDay: Map<LocalDate, List<CoworkerShift>> = shared.shifts.groupBy { it.date }

    fun nameOf(workplaceId: Long?): String? = workplaces.firstOrNull { it.id == workplaceId }?.name

    fun shiftsIn(from: LocalDate, to: LocalDate): List<Occurrence> =
        ScheduleCalendar.between(schedules, planned, from, to, ZoneId.systemDefault())

    /** Shifts from today on that are at the same time as another one. */
    fun clashesIn(from: LocalDate, to: LocalDate, today: LocalDate): Set<Occurrence> =
        // A night shift may collide with one just outside the period.
        ScheduleCalendar.clashing(shiftsIn(from.minusDays(1), to.plusDays(1)))
            .filterTo(mutableSetOf()) { it.date in from..to && it.date >= today }
}

class ScheduleViewModel(private val app: AppContainer) : ViewModel() {
    val state = combine(
        app.workplaces.allSchedules,
        app.workplaces.all,
        combine(app.plans.all, app.daysOff.all, ::Pair),
        app.database.shifts().observeAll(),
        app.shared.view,
    ) { schedules, workplaces, (planned, daysOff), shifts, shared ->
        val overview = Plans.overview(planned, shifts, Instant.now(), ZoneId.systemDefault())
        ScheduleState(schedules, planned, workplaces, overview.unanswered, shared, daysOff.associateBy { it.date })
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun deletePlan(id: Long) {
        app.scope.launch { app.plans.delete(id) }
    }

    fun setSkipped(scheduleId: Long, date: LocalDate, skipped: Boolean) {
        app.scope.launch { app.workplaces.setSkipped(scheduleId, date, skipped) }
    }
}

private enum class View { WEEK, MONTH }

/** One calendar for everything still to come, whether it repeats or not. */
@Composable
fun ScheduleScreen(
    open: (Screen) -> Unit,
    select: (Tab) -> Unit,
    viewModel: ScheduleViewModel = appViewModel(::ScheduleViewModel),
) {
    val current by viewModel.state.collectAsStateWithLifecycle()
    val formats = LocalFormats.current
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current
    val today = LocalDate.now()
    var view by rememberSaveable { mutableStateOf(View.WEEK) }
    /** How many weeks or months ahead of the current one. */
    var stepsAhead by rememberSaveable { mutableLongStateOf(0) }
    var chosenDay by rememberSaveable { mutableStateOf<Long?>(null) }
    /** The weekly shift the user tapped, and on which day. */
    var tapped by remember { mutableStateOf<Occurrence?>(null) }
    /** The day to add something to. */
    var adding by remember { mutableStateOf<LocalDate?>(null) }

    val period = when (view) {
        View.WEEK -> Period.week(today.plusWeeks(stepsAhead), formats.firstDayOfWeek)
        View.MONTH -> Period.month(today.withDayOfMonth(1).plusMonths(stepsAhead))
    }
    val from = checkNotNull(period.from)
    val to = checkNotNull(period.to)
    val selected = chosenDay?.let(LocalDate::ofEpochDay)?.takeIf { it in period }
        ?: if (today in period) today else from

    fun addDayOff(day: LocalDate) = open(Screen.DayOffEditor(day = day.toEpochDay()))
    fun add(day: LocalDate) {
        // What was worked in the past belongs in the history, but sick days are often added later.
        if (day < today) addDayOff(day) else adding = day
    }
    fun edit(shift: Occurrence) {
        if (shift.date < today) addDayOff(shift.date)
        else if (shift.plannedId != null) open(Screen.PlanEditor(shift.plannedId)) else tapped = shift
    }

    ColumnPage(
        title = stringResource(R.string.tab_schedule),
        snackbar = snackbar,
        spacing = 12,
        actions = {
            IconButton({ open(Screen.ShareSchedule) }) {
                Icon(painterResource(R.drawable.ic_group), stringResource(R.string.share_schedule))
            }
            IconButton(
                {
                    // In the month, the chosen day is the one the user is thinking of.
                    adding = if (view == View.MONTH && selected >= today) selected else today.plusDays(1)
                },
            ) {
                Icon(painterResource(R.drawable.ic_add), stringResource(R.string.add_shift))
            }
        },
    ) {
        val state = current ?: return@ColumnPage
        state.unanswered.forEach { planned ->
            UnansweredPlanCard(
                planned,
                state.nameOf(planned.workplaceId),
                onAdd = { open(Screen.PlanEditor(planned.id)) },
                onRemove = { viewModel.deletePlan(planned.id) },
            )
        }
        if (state.shared.isPaused) {
            NoticeCard(
                title = stringResource(R.string.share_paused),
                text = stringResource(R.string.share_paused_short),
                tone = NoticeTone.PROBLEM,
                icon = R.drawable.ic_warning,
                primary = CardAction(stringResource(R.string.share_fix)) { open(Screen.ShareSchedule) },
            )
        }
        if (state.workplaces.isEmpty() && state.planned.isEmpty() &&
            state.daysOff.isEmpty() && !state.shared.isOn
        ) {
            EmptyState(
                icon = R.drawable.ic_calendar_month,
                title = stringResource(R.string.workplace_first),
                text = stringResource(R.string.workplace_first_text),
                action = CardAction(stringResource(R.string.go_to_workplaces)) {
                    select(Tab.WORKPLACES)
                },
            )
            return@ColumnPage
        }

        ViewChoice(view) {
            view = it
            stepsAhead = 0
            chosenDay = null
        }
        PeriodHeader(
            title = when {
                view == View.MONTH -> formats.month(from)
                stepsAhead == 0L -> stringResource(R.string.this_week)
                stepsAhead == 1L -> stringResource(R.string.next_week)
                else -> formats.dateRange(from, to)
            },
            onEarlier = if (stepsAhead > 0) ({ stepsAhead-- }) else null,
            onLater = { stepsAhead++ },
        )

        val shifts = state.shiftsIn(from, to)
        val byDay = shifts.groupBy { it.date }
        val clashes = state.clashesIn(from, to, today)
        if (view == View.WEEK) {
            DayList((0L..6L).map(from::plusDays), byDay, clashes, state, today, ::add, ::edit, open)
        } else {
            MonthGrid(from, byDay, clashes, state.daysOff, state.othersByDay, today, selected) { chosenDay = it.toEpochDay() }
            DayList(listOf(selected), byDay, clashes, state, today, ::add, ::edit, open)
        }
        Column(Modifier.padding(horizontal = 4.dp), Arrangement.spacedBy(4.dp)) {
            if (clashes.isNotEmpty()) {
                val days = clashes.map { it.date }.distinct().sorted()
                Text(
                    stringResource(
                        R.string.schedule_clashes,
                        days.take(3).joinToString { formats.day(it) } + if (days.size > 3) " …" else "",
                    ),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            val planned = shifts.fold(Duration.ZERO) { sum, it -> sum + Duration.between(it.start, it.end) }
            Text(
                if (shifts.isEmpty()) {
                    stringResource(R.string.schedule_empty)
                } else {
                    stringResource(
                        R.string.schedule_total,
                        pluralStringResource(R.plurals.shift_count, shifts.size, shifts.size),
                        formats.duration(planned),
                    )
                },
                style = MaterialTheme.typography.titleMedium,
            )
            val off = state.daysOff.keys.count { it in from..to }
            if (off > 0) {
                Text(
                    pluralStringResource(R.plurals.days_off_count, off, off),
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            if (view == View.MONTH && state.shared.isOn) {
                Text(
                    stringResource(R.string.share_dot_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.tertiary,
                )
            }
            Text(
                stringResource(R.string.schedule_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    adding?.let { day ->
        OptionDialog(
            title = formats.day(day),
            text = null,
            options = listOf(
                stringResource(R.string.add_shift) to { open(Screen.PlanEditor(day = day.toEpochDay())) },
                stringResource(R.string.add_off_option) to { addDayOff(day) },
            ),
            onDismiss = { adding = null },
        )
    }
    tapped?.let { shift ->
        val id = shift.scheduleId ?: return@let
        // Only the user knows whether they mean this day or every week.
        OptionDialog(
            title = formats.day(shift.date),
            text = formats.timeRange(shift.startTime, shift.endTime) + "\n" +
                current?.nameOf(shift.workplaceId).orEmpty(),
            options = listOf(
                stringResource(R.string.change_this_day) to {
                    open(Screen.PlanEditor(day = shift.date.toEpochDay(), replaces = id))
                },
                stringResource(R.string.add_off_option) to { addDayOff(shift.date) },
                stringResource(R.string.take_day_off) to {
                viewModel.setSkipped(id, shift.date, true)
                scope.launch {
                    val result = snackbar.showSnackbar(
                        resources.getString(R.string.day_taken_off, formats.day(shift.date)),
                        resources.getString(R.string.action_undo),
                    )
                    if (result == SnackbarResult.ActionPerformed) {
                        viewModel.setSkipped(id, shift.date, false)
                    }
                }
                },
                stringResource(R.string.change_every_week) to { open(Screen.ScheduleEditor(id)) },
            ),
            onDismiss = { tapped = null },
        )
    }
}

@Composable
private fun ViewChoice(selected: View, onSelect: (View) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        View.entries.forEachIndexed { index, view ->
            SegmentedButton(
                selected = view == selected,
                onClick = { onSelect(view) },
                shape = SegmentedButtonDefaults.itemShape(index, View.entries.size),
                icon = {},
            ) {
                Text(
                    stringResource(if (view == View.WEEK) R.string.span_week else R.string.span_month),
                )
            }
        }
    }
}

/** One line per shift, and one for each day without any. */
@Composable
private fun DayList(
    days: List<LocalDate>,
    byDay: Map<LocalDate, List<Occurrence>>,
    clashes: Set<Occurrence>,
    state: ScheduleState,
    today: LocalDate,
    onAdd: (LocalDate) -> Unit,
    onEdit: (Occurrence) -> Unit,
    open: (Screen) -> Unit,
) {
    Surface(
        Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.cardContainer,
    ) {
        Column {
            days.forEachIndexed { index, day ->
                if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.background)
                val shifts = byDay[day].orEmpty()
                val dayOff = state.daysOff[day]
                if (dayOff != null) {
                    DayRow(day, today, null, null, false, dayOff) { open(Screen.DayOffEditor(dayOff.id)) }
                } else if (shifts.isEmpty()) {
                    DayRow(day, today, null, null, false) { onAdd(day) }
                }
                shifts.forEach { shift ->
                    DayRow(
                        day = day,
                        today = today,
                        shift = shift,
                        // With a single workplace, its name on every row would only be noise.
                        place = state.nameOf(shift.workplaceId).takeIf { state.workplaces.size > 1 },
                        collides = shift in clashes,
                        onClick = { onEdit(shift) },
                    )
                }
                state.othersByDay[day].orEmpty().forEach { CoworkerRow(it) }
            }
        }
    }
}

/** @param shift null for a day without one. [dayOff] says if it is more than just free. */
@Composable
private fun DayRow(
    day: LocalDate,
    today: LocalDate,
    shift: Occurrence?,
    place: String?,
    collides: Boolean,
    dayOff: DayOff? = null,
    onClick: () -> Unit,
) {
    val formats = LocalFormats.current
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .semantics(mergeDescendants = true) {}
            .heightIn(min = 52.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        Arrangement.spacedBy(12.dp),
        Alignment.CenterVertically,
    ) {
        Text(
            formats.day(day),
            Modifier.weight(1f),
            color = if (shift == null || day < today) muted else Color.Unspecified,
            fontWeight = if (day == today) FontWeight.Bold else FontWeight.Normal,
            style = MaterialTheme.typography.bodyLarge,
        )
        if (dayOff != null) {
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    stringResource(dayOffLabel(dayOff.kind)),
                    color = MaterialTheme.colorScheme.tertiary,
                    style = MaterialTheme.typography.bodyLarge,
                )
                Text(paidText(dayOff), color = muted, style = MaterialTheme.typography.bodyMedium)
            }
        } else if (shift == null) {
            Text(
                stringResource(R.string.day_off),
                color = muted,
                style = MaterialTheme.typography.bodyLarge,
            )
        } else {
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    formats.timeRange(shift.startTime, shift.endTime),
                    color = if (day < today) muted else Color.Unspecified,
                    style = MaterialTheme.typography.bodyLarge,
                )
                if (place != null) {
                    Text(place, color = muted, style = MaterialTheme.typography.bodyMedium)
                }
                if (collides) {
                    Text(
                        stringResource(R.string.review_overlaps),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
    }
}

/** "8 h paid" */
@Composable
fun paidText(day: DayOff): String =
    if (day.paidMinutes == 0) stringResource(R.string.off_unpaid)
    else stringResource(R.string.off_paid, LocalFormats.current.duration(day.paid))

/** A shift of somebody else. Only they can change it. */
@Composable
private fun CoworkerRow(shift: CoworkerShift) {
    val color = MaterialTheme.colorScheme.tertiary
    Row(
        Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {}
            .padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
        Arrangement.spacedBy(8.dp),
        Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_group), null, Modifier.size(18.dp), tint = color)
        Text(
            shift.title.ifBlank { stringResource(R.string.share_coworker) },
            Modifier.weight(1f),
            color = color,
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            if (shift.startTime == null || shift.endTime == null) stringResource(R.string.share_all_day)
            else LocalFormats.current.timeRange(shift.startTime, shift.endTime),
            color = color,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

/** Workdays are filled. A tap shows the day below. */
@Composable
private fun MonthGrid(
    firstDay: LocalDate,
    byDay: Map<LocalDate, List<Occurrence>>,
    clashes: Set<Occurrence>,
    daysOff: Map<LocalDate, DayOff>,
    others: Map<LocalDate, List<CoworkerShift>>,
    today: LocalDate,
    selected: LocalDate,
    onSelect: (LocalDate) -> Unit,
) {
    val formats = LocalFormats.current
    val scheme = MaterialTheme.colorScheme
    val off = stringResource(R.string.day_off)
    val overlaps = stringResource(R.string.review_overlaps)
    val blanks = formats.weekdays.indexOf(firstDay.dayOfWeek)
    val cells = List(blanks) { null } + (0L until firstDay.lengthOfMonth()).map(firstDay::plusDays)
    PlainCard {
        Row(Modifier.fillMaxWidth()) {
            formats.weekdays.forEach { day ->
                Text(
                    formats.weekday(day),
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
                        val shifts = byDay[day].orEmpty()
                        val hours = shifts.joinToString {
                            formats.timeRange(it.startTime, it.endTime)
                        }
                        val collides = shifts.any { it in clashes }
                        val theirs = others[day].orEmpty().joinToString("") { ". " + it.title }
                        val shape = MaterialTheme.shapes.small
                        val dayOff = daysOff[day]?.let { stringResource(dayOffLabel(it.kind)) }
                        Box(
                            Modifier
                                .weight(1f)
                                .heightIn(min = 44.dp)
                                .clip(shape)
                                .background(
                                    when {
                                        collides -> scheme.errorContainer
                                        dayOff != null -> scheme.tertiaryContainer
                                        shifts.isEmpty() -> Color.Transparent
                                        else -> scheme.secondaryContainer
                                    },
                                )
                                .then(
                                    if (day == selected) Modifier.border(2.dp, scheme.primary, shape)
                                    else Modifier,
                                )
                                .selectable(day == selected) { onSelect(day) }
                                .semantics {
                                    contentDescription = formats.day(day) + ": " +
                                        listOfNotNull(dayOff, hours.ifEmpty { null }).joinToString().ifEmpty { off } +
                                        (if (collides) ". $overlaps" else "") + theirs
                                },
                            Alignment.Center,
                        ) {
                            Text(
                                day.dayOfMonth.toString(),
                                Modifier.clearAndSetSemantics {},
                                color = when {
                                    collides -> scheme.onErrorContainer
                                    dayOff != null -> scheme.onTertiaryContainer
                                    shifts.isNotEmpty() -> scheme.onSecondaryContainer
                                    day < today -> scheme.onSurfaceVariant
                                    else -> scheme.onSurface
                                },
                                fontWeight = if (day == today) FontWeight.Bold else FontWeight.Normal,
                                style = MaterialTheme.typography.bodyLarge,
                            )
                            if (theirs.isNotEmpty()) {
                                Box(
                                    Modifier
                                        .align(Alignment.BottomCenter)
                                        .padding(bottom = 4.dp)
                                        .size(6.dp)
                                        .background(scheme.tertiary, CircleShape),
                                )
                            }
                        }
                    }
                    repeat(7 - week.size) { Box(Modifier.weight(1f)) }
                }
            }
        }
    }
}
