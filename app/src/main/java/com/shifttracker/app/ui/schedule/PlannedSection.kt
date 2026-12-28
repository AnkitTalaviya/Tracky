package com.shifttracker.app.ui.schedule

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.shifttracker.app.R
import com.shifttracker.app.model.PlannedShift
import com.shifttracker.app.model.ReminderKind
import com.shifttracker.app.ui.Screen
import com.shifttracker.app.ui.common.CardAction
import com.shifttracker.app.ui.common.GroupRow
import com.shifttracker.app.ui.common.LocalFormats
import com.shifttracker.app.ui.common.NoticeCard
import com.shifttracker.app.ui.common.RowGroup
import com.shifttracker.app.ui.common.SectionTitle
import com.shifttracker.app.ui.history.leadTimeText

/** Shifts planned for a single date, with a way to add one. */
@Composable
fun PlannedSection(state: ScheduleState, open: (Screen) -> Unit, onRemove: (Long) -> Unit) {
    val formats = LocalFormats.current
    SectionTitle(stringResource(R.string.planned_shifts))
    fun nameOf(planned: PlannedShift) =
        state.workplaces.firstOrNull { it.id == planned.workplaceId }?.name
    Column {
        state.plans.unanswered.forEach { planned ->
            UnansweredPlanCard(
                planned,
                nameOf(planned),
                onAdd = { open(Screen.PlanEditor(planned.id)) },
                onRemove = { onRemove(planned.id) },
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }
        RowGroup(
            state.plans.upcoming.map { planned ->
                val lead = leadTimeText(planned.reminderMinutes, formats)
                GroupRow(
                    title = stringResource(
                        R.string.day_and_time,
                        formats.relativeDay(planned.date),
                        formats.timeRange(planned.startTime, planned.endTime),
                    ),
                    detail = listOfNotNull(
                        nameOf(planned) ?: stringResource(R.string.no_workplace),
                        when {
                            planned.reminderMinutes == null -> null
                            planned.reminderKind == ReminderKind.ALARM ->
                                stringResource(R.string.plan_alarm, lead)

                            else -> stringResource(R.string.plan_reminder, lead)
                        },
                        planned.notes.takeIf { it.isNotBlank() },
                    ).joinToString("\n"),
                    icon = if (planned.reminderMinutes != null &&
                        planned.reminderKind == ReminderKind.ALARM
                    ) {
                        R.drawable.ic_alarm
                    } else {
                        R.drawable.ic_calendar_month
                    },
                    onClick = { open(Screen.PlanEditor(planned.id)) },
                )
            } + GroupRow(
                title = stringResource(R.string.plan_shift),
                detail = if (state.plans.upcoming.isEmpty()) {
                    stringResource(R.string.plan_shift_text)
                } else {
                    null
                },
                icon = R.drawable.ic_add,
                onClick = { open(Screen.PlanEditor()) },
            ),
        )
    }
}

/** A planned shift is over, but nothing was recorded. The app asks instead of assuming. */
@Composable
fun UnansweredPlanCard(
    planned: PlannedShift,
    workplaceName: String?,
    onAdd: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val formats = LocalFormats.current
    val time = stringResource(
        R.string.day_and_time,
        formats.relativeDay(planned.date),
        formats.timeRange(planned.startTime, planned.endTime),
    )
    NoticeCard(
        title = stringResource(R.string.plan_question),
        text = stringResource(
            R.string.plan_question_text,
            workplaceName ?: stringResource(R.string.no_workplace),
            time,
        ),
        modifier = modifier,
        icon = R.drawable.ic_help,
        primary = CardAction(stringResource(R.string.plan_worked), onAdd),
        secondary = CardAction(stringResource(R.string.plan_not_worked), onRemove),
    )
}
