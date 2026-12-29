package com.shifttracker.app.ui.history

import com.shifttracker.app.export.extraReasonLabel
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.shifttracker.app.AppContainer
import com.shifttracker.app.R
import com.shifttracker.app.domain.EditProblem
import com.shifttracker.app.domain.EndChoice
import com.shifttracker.app.domain.Money
import com.shifttracker.app.domain.PayRates
import com.shifttracker.app.domain.Plans
import com.shifttracker.app.domain.ReviewReason
import com.shifttracker.app.domain.ScheduleCalendar
import com.shifttracker.app.domain.ShiftEdit
import com.shifttracker.app.domain.ShiftHistory
import com.shifttracker.app.format.Formats
import com.shifttracker.app.model.ChangeKind
import com.shifttracker.app.model.PlannedShift
import com.shifttracker.app.model.ReminderKind
import com.shifttracker.app.model.Schedule
import com.shifttracker.app.model.Shift
import com.shifttracker.app.model.ShiftChange
import com.shifttracker.app.model.ShiftTime
import com.shifttracker.app.ui.common.CardAction
import com.shifttracker.app.plans.PlanFile
import com.shifttracker.app.ui.common.Clash
import com.shifttracker.app.ui.common.ClashDialog
import com.shifttracker.app.ui.common.ColumnPage
import com.shifttracker.app.ui.common.ConfirmDialog
import com.shifttracker.app.ui.common.DateField
import com.shifttracker.app.ui.common.DropdownField
import com.shifttracker.app.ui.common.LocalFormats
import com.shifttracker.app.ui.common.NoticeCard
import com.shifttracker.app.ui.common.NoticeTone
import com.shifttracker.app.ui.common.PlainCard
import com.shifttracker.app.ui.common.SourceLabel
import com.shifttracker.app.ui.common.TimeField
import com.shifttracker.app.ui.common.appViewModel
import com.shifttracker.app.ui.common.guardedBack
import com.shifttracker.app.ui.common.jsonSaver
import com.shifttracker.app.ui.common.rememberNow
import com.shifttracker.app.ui.schedule.RepeatUntilField
import com.shifttracker.app.ui.schedule.WeekdayChips
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Currency

/** What the editor was opened for. Whether it saves a record or a plan depends on the times. */
sealed interface EditorTarget {
    /** A missed shift. */
    data object New : EditorTarget

    /**
     * A shift in the future, once or every week.
     *
     * @param replaces the weekly shift that gets other hours on [day].
     */
    data class NewPlan(
        val day: LocalDate? = null,
        val repeats: Boolean = false,
        val replaces: Long? = null,
    ) : EditorTarget

    data class Recorded(val id: Long) : EditorTarget

    data class Planned(val id: Long) : EditorTarget
}

private enum class EndMode { AT, RUNNING, UNKNOWN }

private enum class ExtraKind { NONE, PERCENT, AMOUNT }

private val BREAK_CHOICES = listOf(0, 15, 20, 30, 45, 60, 90, 120)

@Serializable
private data class ShiftForm(
    val workplaceId: Long?,
    val zoneId: String,
    val startMillis: Long,
    val endMode: EndMode,
    /** Also filled in while another mode is chosen, as the time to begin with. */
    val endMillis: Long,
    val notes: String,
    val breakMinutes: Int = 0,
    val extraKind: ExtraKind = ExtraKind.NONE,
    /** The percentage or the amount, as typed. */
    val extra: String = "",
    val useCurrentRate: Boolean = false,
    // Only for a shift that is still to come.
    val reminderMinutes: Int? = DEFAULT_REMINDER_MINUTES,
    val reminderKind: ReminderKind = ReminderKind.NOTIFICATION,
    /** Every week on [days] from the start on, and up to [lastDay] if there is one. */
    val repeats: Boolean = false,
    val days: Set<DayOfWeek> = emptySet(),
    val lastDay: Long? = null,
) {
    val zone: ZoneId get() = ZoneId.of(zoneId)
    val start: Instant get() = Instant.ofEpochMilli(startMillis)
    val end: Instant get() = Instant.ofEpochMilli(endMillis)

    /** Between the chosen times, without the break. */
    val worked: Duration
        get() = Duration.between(
            start.truncatedTo(ChronoUnit.MINUTES),
            end.truncatedTo(ChronoUnit.MINUTES),
        ).minusMinutes(breakMinutes.toLong()).coerceAtLeast(Duration.ZERO)

    private val localStart: LocalDateTime get() = start.atZone(zone).toLocalDateTime()
    private val localEnd: LocalDateTime get() = end.atZone(zone).toLocalDateTime()

    /** A shift that is not over cannot be in the history, so it is saved as a plan. */
    fun isPlan(now: Instant): Boolean =
        repeats || start > now || (endMode == EndMode.AT && end > now)

    val startDate: LocalDate get() = localStart.toLocalDate()

    fun repeating(on: Boolean): ShiftForm =
        copy(repeats = on, days = if (on) setOf(startDate.dayOfWeek) else emptySet(), lastDay = null)

    /** Moves the end along, so that picking another date takes one step instead of two. */
    fun startingAt(newStart: Instant): ShiftForm {
        val length = Duration.between(localStart, localEnd)
        val newEnd = newStart.atZone(zone).toLocalDateTime().plus(length).atZone(zone)
        val newDate = newStart.atZone(zone).toLocalDate()
        return copy(
            // A single weekday follows the date. Several were chosen on purpose.
            days = if (days == setOf(startDate.dayOfWeek)) setOf(newDate.dayOfWeek) else days,
            lastDay = lastDay?.takeIf { it >= newDate.toEpochDay() },
            startMillis = newStart.toEpochMilli(),
            endMillis = newEnd.toInstant().toEpochMilli(),
        )
    }

    fun toPlan(id: Long) = PlannedShift(
        id = id,
        workplaceId = workplaceId,
        date = localStart.toLocalDate(),
        startTime = localStart.toLocalTime().truncatedTo(ChronoUnit.MINUTES),
        endTime = localEnd.toLocalTime().truncatedTo(ChronoUnit.MINUTES),
        notes = notes.trim(),
        reminderMinutes = reminderMinutes,
        reminderKind = reminderKind,
    )

    /** Null as long as no workplace is chosen, because a weekly shift belongs to one. */
    fun toSchedule(): Schedule? = workplaceId?.let {
        Schedule(
            workplaceId = it,
            days = days,
            startTime = localStart.toLocalTime().truncatedTo(ChronoUnit.MINUTES),
            endTime = localEnd.toLocalTime().truncatedTo(ChronoUnit.MINUTES),
            firstDate = startDate,
            lastDate = lastDay?.let(LocalDate::ofEpochDay),
        )
    }

    fun planProblem(): Int? = when {
        end <= start -> R.string.problem_end_before_start
        !Plans.canBePlanned(localStart, localEnd) -> R.string.problem_plan_too_long
        else -> null
    }

    /** Null if there is no extra pay, or if what was typed cannot be understood. */
    fun extraValue(formats: Formats): Long? = when (extraKind) {
        ExtraKind.NONE -> null
        ExtraKind.PERCENT -> formats.parsePercent(extra)
        ExtraKind.AMOUNT -> formats.parseRate(extra)
    }

    fun isExtraValid(formats: Formats): Boolean =
        extraKind == ExtraKind.NONE || extra.isBlank() || extraValue(formats) != null

    fun toEdit(formats: Formats) = ShiftEdit(
        workplaceId = workplaceId,
        start = start,
        end = when (endMode) {
            EndMode.AT -> EndChoice.At(end)
            EndMode.RUNNING -> EndChoice.StillRunning
            EndMode.UNKNOWN -> EndChoice.Unknown
        },
        notes = notes,
        breakMinutes = if (endMode == EndMode.UNKNOWN) 0 else breakMinutes,
        extraPercent = extraValue(formats).takeIf { extraKind == ExtraKind.PERCENT },
        extraAmount = extraValue(formats).takeIf { extraKind == ExtraKind.AMOUNT },
        useCurrentRate = useCurrentRate,
    )

    companion object {
        const val DEFAULT_REMINDER_MINUTES = 60
    }
}

class ShiftDetails(
    val shift: Shift,
    val changes: List<ShiftChange>,
    val reasons: Set<ReviewReason>,
    /** A sensible first value when the user sets the end of a shift that has none. */
    val likelyEnd: Instant,
)

class ShiftEditorViewModel(private val app: AppContainer) : ViewModel() {
    private val shifts = app.database.shifts()

    val workplaces = app.workplaces.all
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val rates = app.pay.rates.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    suspend fun loadPlan(id: Long): PlannedShift? = app.plans.get(id)

    suspend fun loadSchedule(id: Long): Schedule? = app.workplaces.schedule(id)

    /** @param replaces the weekly shift and the day that will not count any more. */
    suspend fun clashOfPlan(planned: PlannedShift, replaces: Pair<Long, LocalDate>?): Clash? {
        val schedules = app.database.weeklyShifts().map {
            if (it.id == replaces?.first) it.copy(skippedDates = it.skippedDates + replaces.second) else it
        }
        val zone = ZoneId.systemDefault()
        return ScheduleCalendar.clashOf(planned, schedules, app.database.plannedShifts().all(), zone)
            ?.let { Clash(it, nameOf(it.workplaceId)) }
    }

    suspend fun clashOfWeekly(schedule: Schedule): Clash? = app.workplaces.clashOf(schedule)
        ?.let { Clash(it, nameOf(it.workplaceId)) }

    suspend fun clashOfRecord(id: Long?, edit: ShiftEdit): Clash? {
        val now = Instant.now()
        val end = when (val choice = edit.end) {
            is EndChoice.At -> choice.time
            EndChoice.StillRunning -> now
            EndChoice.Unknown -> null
        }
        return ShiftHistory.clashOf(id, edit.start, end, shifts.all(), now)?.let(::Clash)
    }

    private suspend fun nameOf(workplaceId: Long?): String? =
        workplaceId?.let { app.workplaces.workplace(it) }?.name

    /** @param replaces the weekly shift and the day on which [planned] takes its place. */
    fun savePlan(planned: PlannedShift, replaces: Pair<Long, LocalDate>? = null) {
        app.scope.launch {
            app.plans.save(planned)
            replaces?.let { (id, day) -> app.workplaces.setSkipped(id, day, true) }
        }
    }

    fun saveWeekly(schedule: Schedule) {
        app.scope.launch { app.workplaces.saveSchedule(schedule) }
    }

    fun deletePlan(id: Long) {
        app.scope.launch { app.plans.delete(id) }
    }

    /** The planned shift took place. It moves to the history with the times the user confirmed. */
    fun recordPlan(plannedId: Long, edit: ShiftEdit) {
        app.scope.launch {
            app.engine.addShift(edit)
            app.plans.delete(plannedId)
        }
    }

    suspend fun load(id: Long): ShiftDetails? {
        val shift = shifts.get(id) ?: return null
        val now = Instant.now()
        val leftAt = app.database.tracking().pendingEnd()?.takeIf { it.shiftId == id }?.leftAt
        return ShiftDetails(
            shift = shift,
            changes = shifts.changesOf(id),
            reasons = ShiftHistory.reviewReasons(shifts.all(), now)[id].orEmpty(),
            likelyEnd = leftAt ?: shift.scheduledEnd?.takeIf { it < now && it > shift.start.at } ?: now,
        )
    }

    fun save(id: Long?, edit: ShiftEdit) {
        app.scope.launch {
            if (id == null) app.engine.addShift(edit) else app.engine.updateShift(id, edit)
        }
    }

    fun confirmTimes(id: Long) {
        app.scope.launch { app.engine.confirmTimes(id) }
    }

    fun delete(id: Long) {
        app.scope.launch { app.engine.deleteShift(id) }
    }
}

private fun formFor(details: ShiftDetails, formats: Formats): ShiftForm {
    val shift = details.shift
    return ShiftForm(
        workplaceId = shift.workplaceId,
        zoneId = shift.zone.id,
        startMillis = shift.start.at.toEpochMilli(),
        endMode = when {
            shift.isActive -> EndMode.RUNNING
            shift.end == null -> EndMode.UNKNOWN
            else -> EndMode.AT
        },
        endMillis = (shift.end?.at ?: details.likelyEnd).toEpochMilli(),
        notes = shift.notes,
        breakMinutes = shift.breakMinutes,
        extraKind = when {
            shift.extraPercent != null -> ExtraKind.PERCENT
            shift.extraAmount != null -> ExtraKind.AMOUNT
            else -> ExtraKind.NONE
        },
        extra = (shift.extraPercent ?: shift.extraAmount)?.let(formats::editableRate).orEmpty(),
    )
}

private fun formFor(planned: PlannedShift): ShiftForm {
    val zone = ZoneId.systemDefault()
    val times = ScheduleCalendar.occurrence(planned, zone)
    return ShiftForm(
        workplaceId = planned.workplaceId,
        zoneId = zone.id,
        startMillis = times.start.toEpochMilli(),
        endMode = EndMode.AT,
        endMillis = times.end.toEpochMilli(),
        notes = planned.notes,
        reminderMinutes = planned.reminderMinutes,
        reminderKind = planned.reminderKind,
    )
}

/** The hours of a weekly shift on one [day], to be changed for that day alone. */
private fun formFor(schedule: Schedule, day: LocalDate): ShiftForm {
    val zone = ZoneId.systemDefault()
    val times = ScheduleCalendar.occurrence(schedule, day, zone)
    return formForNewShift(day).copy(
        workplaceId = schedule.workplaceId,
        startMillis = times.start.toEpochMilli(),
        endMillis = times.end.toEpochMilli(),
        reminderMinutes = null,
    )
}

/** Tomorrow, unless a day was tapped. A weekly shift begins today, on the usual workdays. */
private fun formForNewPlan(target: EditorTarget.NewPlan): ShiftForm {
    val today = LocalDate.now()
    if (!target.repeats) return formForNewShift(target.day ?: today.plusDays(1))
    return formForNewShift(target.day ?: today).copy(
        repeats = true,
        days = DayOfWeek.entries.toSet() - DayOfWeek.SATURDAY - DayOfWeek.SUNDAY,
    )
}

/** From nine to five. */
private fun formForNewShift(day: LocalDate): ShiftForm {
    val zone = ZoneId.systemDefault()
    return ShiftForm(
        workplaceId = null,
        zoneId = zone.id,
        startMillis = day.atTime(9, 0).atZone(zone).toInstant().toEpochMilli(),
        endMode = EndMode.AT,
        endMillis = day.atTime(17, 0).atZone(zone).toInstant().toEpochMilli(),
        notes = "",
    )
}

@Composable
fun ShiftEditorScreen(
    target: EditorTarget,
    onClose: () -> Unit,
    viewModel: ShiftEditorViewModel = appViewModel(::ShiftEditorViewModel),
) {
    val now by rememberNow()
    val workplaces by viewModel.workplaces.collectAsStateWithLifecycle()
    val rates by viewModel.rates.collectAsStateWithLifecycle()
    var details by remember { mutableStateOf<ShiftDetails?>(null) }
    var original by rememberSaveable(stateSaver = jsonSaver()) {
        mutableStateOf(
            when (target) {
                EditorTarget.New -> formForNewShift(LocalDate.now().minusDays(1))
                is EditorTarget.NewPlan ->
                    if (target.replaces == null) formForNewPlan(target) else null

                else -> null
            },
        )
    }
    var edited by rememberSaveable(stateSaver = jsonSaver()) {
        mutableStateOf<ShiftForm?>(original)
    }
    val formats = LocalFormats.current
    LaunchedEffect(target) {
        val loaded = when (target) {
            is EditorTarget.Recorded -> viewModel.load(target.id)?.let {
                details = it
                formFor(it, formats)
            }

            is EditorTarget.Planned -> viewModel.loadPlan(target.id)?.let(::formFor)
            is EditorTarget.NewPlan -> viewModel.loadSchedule(target.replaces ?: return@LaunchedEffect)
                ?.let { formFor(it, target.day ?: LocalDate.now()) }

            else -> return@LaunchedEffect
        } ?: return@LaunchedEffect onClose()
        if (original == null) {
            original = loaded
            edited = loaded
        }
    }

    LaunchedEffect(workplaces) {
        // With a single workplace there is nothing to choose, unless the user already did.
        val only = workplaces?.singleOrNull() ?: return@LaunchedEffect
        val isNew = target == EditorTarget.New ||
            target is EditorTarget.NewPlan && target.replaces == null
        if (isNew && edited == original && edited?.workplaceId == null) {
            original = original?.copy(workplaceId = only.id)
            edited = original
        }
    }

    var askDelete by rememberSaveable { mutableStateOf(false) }
    val back = guardedBack(edited != original, onClose)
    val form = edited
    val isRecorded = target is EditorTarget.Recorded
    val isPlan = !isRecorded && form?.isPlan(now) == true
    val edit = form?.toEdit(formats)
    val problem = if (isPlan) null else edit?.problem(now)
    val planProblem = if (isPlan) form.planProblem() else null
    val canSave = problem == null && planProblem == null &&
        (isPlan || form?.isExtraValid(formats) == true) &&
        (!form.repeats || form.days.isNotEmpty() && form.workplaceId != null)

    val replaces = (target as? EditorTarget.NewPlan)?.let { plan ->
        plan.replaces?.let { id -> plan.day?.let { id to it } }
    }
    val scope = rememberCoroutineScope()
    var clash by remember { mutableStateOf<Clash?>(null) }
    var checking by remember { mutableStateOf(false) }

    suspend fun findClash(): Clash? {
        if (form == null || edit == null) return null
        // Who only corrects the pay or the notes does not need to hear about the times again.
        val sameTimes = original?.let {
            it.startMillis == form.startMillis && it.endMillis == form.endMillis &&
                it.endMode == form.endMode
        } == true
        return when {
            form.repeats -> form.toSchedule()?.let { viewModel.clashOfWeekly(it) }
            isPlan -> {
                val id = (target as? EditorTarget.Planned)?.id
                if (id != null && sameTimes) null
                else viewModel.clashOfPlan(form.toPlan(id ?: 0), replaces)
            }

            target is EditorTarget.Recorded ->
                if (sameTimes) null else viewModel.clashOfRecord(target.id, edit)

            else -> viewModel.clashOfRecord(null, edit)
        }
    }

    fun save() {
        if (form == null || edit == null) return
        when (target) {
            is EditorTarget.Recorded -> viewModel.save(target.id, edit)
            is EditorTarget.Planned ->
                if (isPlan) viewModel.savePlan(form.toPlan(target.id))
                else viewModel.recordPlan(target.id, edit)

            else -> when {
                form.repeats -> form.toSchedule()?.let(viewModel::saveWeekly)
                isPlan -> viewModel.savePlan(form.toPlan(id = 0), replaces)

                else -> viewModel.save(null, edit)
            }
        }
        onClose()
    }

    ColumnPage(
        title = stringResource(
            when {
                isRecorded || target is EditorTarget.Planned -> R.string.edit_shift
                target is EditorTarget.NewPlan && target.replaces != null -> R.string.edit_shift
                else -> R.string.add_shift
            },
        ),
        onBack = back,
        actions = {
            if (isRecorded || target is EditorTarget.Planned) {
                IconButton({ askDelete = true }) {
                    Icon(
                        painterResource(R.drawable.ic_delete),
                        stringResource(R.string.delete_shift),
                    )
                }
            }
            TextButton(
                enabled = form != null && canSave && !checking,
                onClick = {
                    checking = true
                    scope.launch {
                        val found = findClash()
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
        if (form == null || workplaces == null) return@ColumnPage
        val shift = details?.shift
        details?.let { current ->
            ReviewNotice(current.reasons) {
                viewModel.confirmTimes(current.shift.id)
                onClose()
            }
        }

        if (target is EditorTarget.Planned && !isPlan) {
            NoticeCard(
                title = stringResource(R.string.plan_over),
                text = stringResource(R.string.plan_over_text),
                icon = R.drawable.ic_help,
            )
        } else if (isPlan && target == EditorTarget.New) {
            NoticeCard(
                title = stringResource(R.string.saved_as_plan),
                text = stringResource(R.string.saved_as_plan_text),
                icon = R.drawable.ic_info,
            )
        }

        val places = workplaces.orEmpty()
        val none = stringResource(R.string.no_workplace)
        DropdownField(
            label = stringResource(R.string.workplace),
            options = places.map { it.id } + null,
            selected = form.workplaceId,
            text = { chosen ->
                places.firstOrNull { it.id == chosen }?.name
                    // The workplace was deleted, but the shift remembers its name.
                    ?: shift?.workplaceName?.takeIf { shift.workplaceId == chosen }
                    ?: none
            },
            onSelect = { edited = form.copy(workplaceId = it) },
            modifier = Modifier.fillMaxWidth(),
        )

        TimeCard(
            title = stringResource(R.string.start),
            value = form.start,
            zone = form.zone,
            recorded = shift?.start,
            onChange = {
                edited = if (isRecorded) form.copy(startMillis = it.toEpochMilli())
                else form.startingAt(it)
            },
        )
        if (isPlan) {
            PlannedEndCard(form, planProblem) {
                edited = form.copy(endMode = EndMode.AT, endMillis = it.toEpochMilli())
            }
            if (target is EditorTarget.NewPlan && target.replaces == null) {
                RepeatCard(form) { edited = it }
            }
            // Weekly shifts have neither a reminder nor notes.
            if (!form.repeats) ReminderCard(
                minutes = form.reminderMinutes,
                kind = form.reminderKind,
                start = form.start,
                zone = form.zone,
                now = now,
                onMinutesChange = { edited = form.copy(reminderMinutes = it) },
                onKindChange = { edited = form.copy(reminderKind = it) },
            )
        } else {
            EndCard(form, shift, now, problem) { edited = it }
            rates?.let { PayCard(form, shift, it) { changed -> edited = changed } }
        }
        if (problem == EditProblem.START_IN_FUTURE) ProblemText(problem)

        if (!form.repeats) OutlinedTextField(
            value = form.notes,
            onValueChange = { edited = form.copy(notes = it.take(PlanFile.LONGEST_NOTE)) },
            label = { Text(stringResource(R.string.notes)) },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            minLines = 2,
            modifier = Modifier.fillMaxWidth(),
        )
        details?.let { ChangeHistory(it) }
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
            title = stringResource(R.string.delete_shift_title),
            text = stringResource(
                if (isRecorded) R.string.delete_shift_text else R.string.delete_plan_text,
            ),
            confirmLabel = stringResource(R.string.delete),
            onConfirm = {
                when (target) {
                    is EditorTarget.Recorded -> viewModel.delete(target.id)
                    is EditorTarget.Planned -> viewModel.deletePlan(target.id)
                    else -> Unit
                }
                onClose()
            },
            onDismiss = { askDelete = false },
        )
    }
}

@Composable
private fun RepeatCard(form: ShiftForm, onChange: (ShiftForm) -> Unit) {
    PlainCard {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .toggleable(form.repeats, role = Role.Switch) { onChange(form.repeating(it)) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.repeat_weekly),
                Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
            )
            Switch(form.repeats, onCheckedChange = null)
        }
        if (form.repeats) {
            WeekdayChips(form.days) { onChange(form.copy(days = it)) }
            RepeatUntilField(form.startDate, form.lastDay?.let(LocalDate::ofEpochDay)) {
                onChange(form.copy(lastDay = it?.toEpochDay()))
            }
            if (form.workplaceId == null) {
                Text(
                    stringResource(R.string.repeat_needs_workplace),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun PlannedEndCard(form: ShiftForm, problem: Int?, onChange: (Instant) -> Unit) {
    val title = stringResource(R.string.end)
    PlainCard {
        Text(title, style = MaterialTheme.typography.titleMedium)
        DateAndTime(title, form.end, form.zone, onChange)
        if (problem != null) {
            Text(
                stringResource(problem),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        } else {
            val duration = LocalFormats.current.duration(Duration.between(form.start, form.end))
            Text(
                stringResource(R.string.duration_is, duration),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun BreakField(form: ShiftForm, onChange: (ShiftForm) -> Unit) {
    val none = stringResource(R.string.no_break)
    val formats = LocalFormats.current
    DropdownField(
        label = stringResource(R.string.unpaid_break),
        options = (BREAK_CHOICES + form.breakMinutes).distinct().sorted(),
        selected = form.breakMinutes,
        text = { if (it == 0) none else formats.duration(Duration.ofMinutes(it.toLong())) },
        onSelect = { onChange(form.copy(breakMinutes = it)) },
        modifier = Modifier.fillMaxWidth(),
    )
}

/** What the shift pays. The rate comes from the settings, and only extra pay is entered here. */
@Composable
private fun PayCard(
    form: ShiftForm,
    shift: Shift?,
    rates: PayRates,
    onChange: (ShiftForm) -> Unit,
) {
    val formats = LocalFormats.current
    val currency = rates.currency
    val usual = rates.usualRate(form.workplaceId)
    val kept = shift?.hourlyRate
        ?.takeIf { form.workplaceId == shift.workplaceId && !form.useCurrentRate }
    val rate = kept ?: usual
    val keptRules = shift?.payRules?.takeIf { !form.useCurrentRate }
    val rules = keptRules ?: rates.rules
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    PlainCard {
        Text(stringResource(R.string.pay), style = MaterialTheme.typography.titleMedium)
        Text(
            rate?.let { stringResource(R.string.rate_per_hour, formats.money(it, currency)) }
                ?: stringResource(R.string.rate_missing),
            style = MaterialTheme.typography.bodyMedium,
            color = muted,
        )
        if (kept != null && usual != null && kept != usual) {
            TextButton({ onChange(form.copy(useCurrentRate = true)) }) {
                Text(stringResource(R.string.use_current_rate, formats.money(usual, currency)))
            }
        } else if (rate != null && keptRules != null && keptRules != rates.rules) {
            TextButton({ onChange(form.copy(useCurrentRate = true)) }) {
                Text(stringResource(R.string.use_current_rules))
            }
        }

        Text(stringResource(R.string.extra_pay), style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ExtraKind.entries.forEach { kind ->
                FilterChip(
                    selected = form.extraKind == kind,
                    // 25 percent and 25 euros have nothing in common, so the field starts empty.
                    onClick = {
                        if (kind != form.extraKind) onChange(form.copy(extraKind = kind, extra = ""))
                    },
                    label = {
                        Text(
                            when (kind) {
                                ExtraKind.NONE -> stringResource(R.string.extra_none)
                                ExtraKind.PERCENT -> stringResource(R.string.extra_percent)
                                ExtraKind.AMOUNT -> stringResource(R.string.extra_amount)
                            },
                        )
                    },
                )
            }
        }
        if (form.extraKind != ExtraKind.NONE) {
            val isError = !form.isExtraValid(formats)
            OutlinedTextField(
                value = form.extra,
                onValueChange = { onChange(form.copy(extra = it)) },
                label = { Text(stringResource(R.string.extra_pay)) },
                suffix = {
                    Text(if (form.extraKind == ExtraKind.PERCENT) "%" else currency.currencyCode)
                },
                supportingText = if (isError) {
                    {
                        Text(
                            stringResource(
                                if (form.extraKind == ExtraKind.PERCENT) R.string.percent_invalid
                                else R.string.rate_invalid,
                            ),
                        )
                    }
                } else {
                    null
                },
                isError = isError,
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth(),
            )
        }

        val value = form.extraValue(formats)
        if (form.endMode != EndMode.AT || form.end <= form.start) {
            // A percentage raises every hour alike, so its rate is known before the shift ends.
            if (form.extraKind == ExtraKind.PERCENT && rate != null && value != null) {
                PerHourLine(rate + Money.percentOf(rate, value, currency), currency)
            }
            return@PlainCard
        }
        val base = rate?.let { Money.pay(it, form.worked, currency) }
        val extra = when (form.extraKind) {
            ExtraKind.NONE -> null
            ExtraKind.PERCENT ->
                if (base == null || value == null) null else Money.percentOf(base, value, currency)

            ExtraKind.AMOUNT -> value?.let { Money.rounded(it, currency) }
        }
        val automatic = rate?.let {
            rates.automaticExtras(rules, it, form.start, form.end, form.worked, form.zone)
        }.orEmpty()
        val allExtra = automatic.sumOf { it.amount } + (extra ?: 0)
        val hasExtra = automatic.isNotEmpty() || extra != null
        if (base != null && hasExtra) {
            AmountLine(
                stringResource(R.string.hours_times_rate, formats.duration(form.worked)),
                formats.money(base, currency),
            )
            automatic.forEach {
                AmountLine(
                    stringResource(
                        R.string.auto_extra_line,
                        stringResource(extraReasonLabel(it.reason)),
                        formats.duration(it.time),
                        formats.percent(it.percent),
                    ),
                    "+" + formats.money(it.amount, currency),
                )
            }
            extra?.let {
                AmountLine(stringResource(R.string.extra_pay), "+" + formats.money(it, currency))
            }
        }
        if (base != null || extra != null) {
            AmountLine(
                stringResource(R.string.total),
                formats.money((base ?: 0) + allExtra, currency),
                isTotal = true,
            )
        }
        if (rate != null && base != null && hasExtra) {
            val perHour = if (automatic.isEmpty() && form.extraKind == ExtraKind.PERCENT && value != null) {
                rate + Money.percentOf(rate, value, currency)
            } else {
                Money.perHour(base + allExtra, form.worked, currency)
            }
            perHour?.let { PerHourLine(it, currency) }
        }
    }
}

/** What an hour pays once the extra pay is included. */
@Composable
private fun PerHourLine(amount: Long, currency: Currency) {
    AmountLine(
        stringResource(R.string.per_hour_with_extra),
        LocalFormats.current.money(amount, currency),
    )
}

@Composable
private fun AmountLine(label: String, amount: String, isTotal: Boolean = false) {
    val style = if (isTotal) MaterialTheme.typography.titleMedium
    else MaterialTheme.typography.bodyMedium
    Row(
        Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {},
        Arrangement.spacedBy(12.dp),
    ) {
        Text(label, Modifier.weight(1f), style = style)
        Text(amount, style = style)
    }
}

@Composable
private fun ReviewNotice(reasons: Set<ReviewReason>, onConfirm: () -> Unit) {
    if (reasons.isEmpty()) return
    val uncertain = ReviewReason.START_UNCERTAIN in reasons || ReviewReason.END_UNCERTAIN in reasons
    NoticeCard(
        title = stringResource(R.string.please_check),
        text = reasons.map { reviewText(it) }.joinToString("\n") +
            if (uncertain) "\n" + stringResource(R.string.uncertain_text) else "",
        tone = NoticeTone.ATTENTION,
        icon = R.drawable.ic_warning,
        primary = if (uncertain) {
            CardAction(stringResource(R.string.times_are_right), onConfirm)
        } else {
            null
        },
    )
}

@Composable
private fun TimeCard(
    title: String,
    value: Instant,
    zone: ZoneId,
    recorded: ShiftTime?,
    onChange: (Instant) -> Unit,
) {
    PlainCard {
        Text(title, style = MaterialTheme.typography.titleMedium)
        DateAndTime(title, value, zone, onChange)
        RecordedTime(recorded, zone)
    }
}

@Composable
private fun EndCard(
    form: ShiftForm,
    shift: Shift?,
    now: Instant,
    problem: EditProblem?,
    onChange: (ShiftForm) -> Unit,
) {
    val title = stringResource(R.string.end)
    val formats = LocalFormats.current
    PlainCard {
        Text(title, style = MaterialTheme.typography.titleMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            EndMode.entries.forEach { mode ->
                if (mode != EndMode.RUNNING || shift?.isActive == true) {
                    FilterChip(
                        selected = form.endMode == mode,
                        onClick = { onChange(form.copy(endMode = mode)) },
                        label = {
                            Text(
                                stringResource(
                                    when (mode) {
                                        EndMode.AT -> R.string.end_at_time
                                        EndMode.RUNNING -> R.string.running_now
                                        EndMode.UNKNOWN -> R.string.end_not_known
                                    },
                                ),
                            )
                        },
                    )
                }
            }
        }
        when (form.endMode) {
            EndMode.AT -> {
                DateAndTime(title, form.end, form.zone) {
                    onChange(form.copy(endMillis = it.toEpochMilli()))
                }
                BreakField(form, onChange)
                if (problem != null && problem != EditProblem.START_IN_FUTURE) {
                    ProblemText(problem)
                } else if (form.end > form.start) {
                    Text(
                        stringResource(R.string.worked_is, formats.duration(form.worked)),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                RecordedTime(shift?.end, form.zone)
            }

            EndMode.RUNNING -> {
                BreakField(form, onChange)
                val worked = Duration.between(form.start, now)
                    .minusMinutes(form.breakMinutes.toLong()).coerceAtLeast(Duration.ZERO)
                Text(
                    stringResource(R.string.worked_is, formats.duration(worked)),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }

            EndMode.UNKNOWN -> Text(
                stringResource(R.string.end_not_known_text),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun DateAndTime(
    title: String,
    value: Instant,
    zone: ZoneId,
    onChange: (Instant) -> Unit,
) {
    val local = value.atZone(zone)
    val shownTime = local.toLocalTime().truncatedTo(ChronoUnit.MINUTES)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        DateField(
            stringResource(R.string.date_of, title),
            local.toLocalDate(),
            { date -> onChange(moment(date, local.toLocalTime(), zone)) },
            Modifier.weight(1f),
        )
        TimeField(
            stringResource(R.string.time_of, title),
            shownTime,
            // Confirming the shown time must not drop the seconds and count as a change.
            { time -> if (time != shownTime) onChange(moment(local.toLocalDate(), time, zone)) },
            Modifier.weight(1f),
        )
    }
}

private fun moment(date: LocalDate, time: LocalTime, zone: ZoneId): Instant =
    date.atTime(time).atZone(zone).toInstant()

/** Where the saved time came from, and what the location events said. */
@Composable
private fun RecordedTime(recorded: ShiftTime?, zone: ZoneId) {
    if (recorded == null) return
    val formats = LocalFormats.current
    SourceLabel(recorded.source)
    val detectedAt = recorded.detectedAt ?: return
    val receivedAt = recorded.receivedAt ?: return
    Text(
        stringResource(
            R.string.event_times,
            formats.day(detectedAt.atZone(zone).toLocalDate()),
            formats.preciseTime(detectedAt, zone),
            formats.preciseTime(receivedAt, zone),
        ),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun ProblemText(problem: EditProblem) = Text(
    stringResource(
        when (problem) {
            EditProblem.START_IN_FUTURE -> R.string.problem_start_future
            EditProblem.END_BEFORE_START -> R.string.problem_end_before_start
            EditProblem.END_IN_FUTURE -> R.string.problem_end_future
            EditProblem.BREAK_TOO_LONG -> R.string.problem_break_too_long
        },
    ),
    style = MaterialTheme.typography.bodyMedium,
    color = MaterialTheme.colorScheme.error,
)

@Composable
private fun ChangeHistory(details: ShiftDetails) {
    val formats = LocalFormats.current
    val zone = details.shift.zone
    PlainCard {
        Text(stringResource(R.string.change_history), style = MaterialTheme.typography.titleMedium)
        details.changes.forEach { change ->
            Column {
                Text(describe(change, zone), style = MaterialTheme.typography.bodyMedium)
                Text(
                    formats.moment(change.changedAt, ZoneId.systemDefault()),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun describe(change: ShiftChange, zone: ZoneId): String {
    val formats = LocalFormats.current
    val none = stringResource(R.string.change_none)
    fun time(value: String?) = value?.let { formats.moment(Instant.parse(it), zone) } ?: none
    return when (change.kind) {
        ChangeKind.CREATED -> stringResource(R.string.change_created)
        ChangeKind.START ->
            stringResource(R.string.change_start, time(change.oldValue), time(change.newValue))

        ChangeKind.END ->
            stringResource(R.string.change_end, time(change.oldValue), time(change.newValue))

        ChangeKind.WORKPLACE -> stringResource(
            R.string.change_workplace,
            change.oldValue ?: none,
            change.newValue ?: none,
        )

        ChangeKind.NOTES -> stringResource(R.string.change_notes)
        ChangeKind.REOPENED -> stringResource(R.string.change_reopened, time(change.oldValue))
        ChangeKind.CONFIRMED -> stringResource(R.string.change_confirmed)
        ChangeKind.RATE -> stringResource(R.string.change_rate)
        ChangeKind.BREAK -> stringResource(R.string.change_break)
        ChangeKind.EXTRA -> stringResource(R.string.change_extra)
    }
}
