package com.shifttracker.app.ui.home

import com.shifttracker.app.ui.history.daysOffText
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shifttracker.app.OpenRequest
import com.shifttracker.app.R
import com.shifttracker.app.domain.ShiftHistory
import com.shifttracker.app.domain.StayRules
import com.shifttracker.app.export.ExportFormat
import com.shifttracker.app.export.Period
import com.shifttracker.app.model.Shift
import com.shifttracker.app.ui.Screen
import com.shifttracker.app.ui.Tab
import com.shifttracker.app.ui.common.CardAction
import com.shifttracker.app.ui.common.ColumnPage
import com.shifttracker.app.ui.common.GroupRow
import com.shifttracker.app.ui.common.LocalFormats
import com.shifttracker.app.ui.common.NoticeCard
import com.shifttracker.app.ui.common.RowGroup
import com.shifttracker.app.ui.common.appViewModel
import com.shifttracker.app.ui.common.rememberNow
import com.shifttracker.app.ui.export.ExportViewModel
import com.shifttracker.app.ui.export.rememberFileActions
import com.shifttracker.app.ui.schedule.UnansweredPlanCard
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Where the user wants to clock in: a workplace, or explicitly none. */
private const val NOT_CHOSEN = -1L
private const val NO_WORKPLACE = 0L

@Composable
fun HomeScreen(
    open: (Screen) -> Unit,
    select: (Tab) -> Unit,
    customTime: OpenRequest.CustomTime?,
    onCustomTimeHandled: () -> Unit,
    viewModel: HomeViewModel = appViewModel(::HomeViewModel),
) {
    val current by viewModel.state.collectAsStateWithLifecycle()
    val formats = LocalFormats.current
    val now by rememberNow()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current
    var question by rememberSaveable { mutableStateOf<CustomQuestion?>(null) }
    var questionId by rememberSaveable { mutableLongStateOf(0) }
    LaunchedEffect(customTime) {
        if (customTime != null) {
            question = customTime.question
            questionId = customTime.id
            onCustomTimeHandled()
        }
    }
    var choice by rememberSaveable { mutableLongStateOf(NOT_CHOSEN) }

    fun offerUndo(message: String, failure: Int, undo: suspend () -> Boolean) {
        scope.launch {
            val result = snackbar.showSnackbar(
                message,
                resources.getString(R.string.action_undo),
                duration = SnackbarDuration.Long,
            )
            if (result == SnackbarResult.ActionPerformed && !undo()) {
                snackbar.showSnackbar(resources.getString(failure))
            }
        }
    }

    ColumnPage(formats.longDay(LocalDate.now()), snackbar = snackbar) {
        val state = current ?: return@ColumnPage
        val running = state.running

        if (running == null) {
            val workplaceId = when {
                choice == NO_WORKPLACE -> null
                state.workplace(choice) != null -> choice
                else -> state.suggestedWorkplaceId
            }
            OffShiftPanel(
                state = state,
                now = now,
                workplaceId = workplaceId,
                onChooseWorkplace = { choice = it ?: NO_WORKPLACE },
                onClockIn = {
                    scope.launch {
                        val shift = viewModel.clockIn(workplaceId) ?: return@launch
                        choice = NOT_CHOSEN
                        offerUndo(
                            resources.getString(
                                R.string.clocked_in_at,
                                formats.time(shift.start.at, shift.zone),
                            ),
                            R.string.undo_start_failed,
                        ) { viewModel.undoClockIn(shift) }
                    }
                },
            )
        } else {
            OnShiftPanel(
                shift = running,
                schedule = state.runningSchedule,
                rates = state.rates,
                onEdit = { open(Screen.ShiftEditor(running.id)) },
                onClockOut = {
                    scope.launch {
                        val shift = viewModel.clockOut() ?: return@launch
                        val end = shift.end ?: return@launch
                        offerUndo(
                            resources.getString(
                                R.string.clocked_out_at,
                                formats.time(end.at, shift.zone),
                            ),
                            R.string.undo_end_failed,
                        ) { viewModel.undoClockOut(shift) }
                    }
                },
            )
        }

        question?.let { asked ->
            CustomTimeQuestion(asked, questionId, state, now, viewModel, { question = null }) {
                scope.launch { snackbar.showSnackbar(resources.getString(R.string.answer_too_late)) }
            }
        }
        QuestionCards(
            state = state,
            now = now,
            viewModel = viewModel,
            onSetEnd = { open(Screen.ShiftEditor(it)) },
            onCustomTime = { asked, id ->
                question = asked
                questionId = id
            },
            onSwitchFailed = {
                scope.launch { snackbar.showSnackbar(resources.getString(R.string.switch_failed)) }
            },
        )
        state.unanswered.forEach { planned ->
            UnansweredPlanCard(
                planned,
                state.workplace(planned.workplaceId)?.name,
                onAdd = { open(Screen.PlanEditor(planned.id)) },
                onRemove = { viewModel.deletePlan(planned.id) },
            )
        }
        val today = LocalDate.now()
        val payPeriod = state.rates.period
        val current = payPeriod.at(today)
        RowGroup(
            listOf(
                earnedRow(
                    stringResource(R.string.this_week),
                    null,
                    R.drawable.ic_timer,
                    Period.week(today, formats.firstDayOfWeek),
                    state,
                    now,
                ) { select(Tab.HISTORY) },
                earnedRow(
                    stringResource(if (payPeriod.isCustom) R.string.this_pay_period else R.string.this_month),
                    formats.dateRange(checkNotNull(current.from), checkNotNull(current.to))
                        .takeIf { payPeriod.isCustom },
                    R.drawable.ic_calendar_month,
                    current,
                    state,
                    now,
                ) { select(Tab.HISTORY) },
            ),
        )

        TrackingCards(state, open)

        if (state.isBackupDue) {
            val files = rememberFileActions(appViewModel(::ExportViewModel), snackbar)
            NoticeCard(
                title = stringResource(R.string.backup_due),
                text = stringResource(R.string.backup_due_text),
                icon = R.drawable.ic_download,
                primary = CardAction(stringResource(R.string.backup_save)) {
                    files.save(ExportFormat.BACKUP, Period.ALL, null, true)
                },
                secondary = CardAction(stringResource(R.string.backup_later)) {
                    viewModel.postponeBackup()
                },
            )
        }
    }
}

/** What was worked and earned in [period] so far. Paid days off count towards the pay. */
@Composable
private fun earnedRow(
    title: String,
    detail: String?,
    icon: Int,
    period: Period,
    state: HomeState,
    now: Instant,
    onClick: () -> Unit,
): GroupRow {
    val formats = LocalFormats.current
    val today = LocalDate.now()
    val shifts = state.shifts.filter { ShiftHistory.dayOf(it) in period }
    val daysOff = state.daysOff.filter { it.date in period && it.date <= today }
    return GroupRow(
        title = title,
        detail = listOfNotNull(detail, daysOffText(daysOff, state.rates, showsPay = false))
            .joinToString("\n").ifEmpty { null },
        icon = icon,
        value = listOfNotNull(
            formats.duration(ShiftHistory.total(shifts, now)),
            state.rates.total(shifts, daysOff, now)?.let { formats.money(it, state.rates.currency) },
        ).joinToString("\n"),
        onClick = onClick,
    )
}

/** The dialog behind "Custom start", "Custom end" and "Custom times". */
@Composable
private fun CustomTimeQuestion(
    question: CustomQuestion,
    id: Long,
    state: HomeState,
    now: Instant,
    viewModel: HomeViewModel,
    onDismiss: () -> Unit,
    onTooLate: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val here = ZoneId.systemDefault()
    val settings = state.settings
    val arrival = state.arrivals.firstOrNull { (place) -> place.id == id }
    val visit = state.visits.firstOrNull { (_, visit) -> visit.id == id }
    val running = state.running

    fun answer(action: suspend () -> Boolean) {
        scope.launch { if (!action()) onTooLate() }
    }

    when {
        question == CustomQuestion.START && arrival != null && running == null -> {
            val (workplace, arrived) = arrival
            val offered =
                StayRules.startFor(arrived.arrivedAt, settings, here, now, state.previousEnd)
            CustomTimesDialog(
                title = stringResource(R.string.custom_start_title, workplace.name),
                start = TimeChoice(offered, listOf(offered, arrived.arrivedAt)),
                end = null,
                runningSince = null,
                zone = here,
                now = now,
                confirmLabel = stringResource(R.string.action_start_shift),
                onConfirm = { start, _ ->
                    if (start != null) answer { viewModel.startAt(workplace.id, start) }
                },
                onDismiss = onDismiss,
            )
        }

        question == CustomQuestion.END && running?.id == id -> {
            val leftAt = state.pendingEnd?.takeIf { it.departureSeen }?.leftAt
            val offered = leftAt
                ?.let { StayRules.endFor(it, settings, running.zone, now, running.start.at) }
            val planned = running.scheduledEnd?.takeIf { it > running.start.at && it <= now }
            CustomTimesDialog(
                title = stringResource(R.string.custom_end_title),
                start = null,
                end = TimeChoice(offered ?: planned ?: now, listOfNotNull(offered, leftAt, planned)),
                runningSince = running.start.at,
                zone = running.zone,
                now = now,
                confirmLabel = stringResource(R.string.action_end_shift),
                onConfirm = { _, end ->
                    if (end != null) answer { viewModel.endAt(running.id, end) }
                },
                onDismiss = onDismiss,
            )
        }

        question == CustomQuestion.VISIT && visit != null -> {
            val (workplace, stay) = visit
            val (start, end) = StayRules.timesFor(stay, settings, here, now)
            CustomTimesDialog(
                title = stringResource(R.string.visit_title, workplace.name),
                start = TimeChoice(start, listOf(start, stay.arrivedAt)),
                end = TimeChoice(end, if (stay.departureSeen) listOf(end, stay.leftAt) else emptyList()),
                runningSince = null,
                zone = here,
                now = now,
                confirmLabel = stringResource(R.string.add_shift),
                onConfirm = { from, to ->
                    if (from != null && to != null) {
                        answer { viewModel.recordVisit(stay.id, from to to) }
                    }
                },
                onDismiss = onDismiss,
            )
        }

        // Answered or changed since the notification was sent.
        else -> LaunchedEffect(question, id) {
            onDismiss()
            onTooLate()
        }
    }
}
