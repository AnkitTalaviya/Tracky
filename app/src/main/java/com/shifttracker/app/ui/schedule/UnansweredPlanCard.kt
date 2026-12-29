package com.shifttracker.app.ui.schedule

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.shifttracker.app.R
import com.shifttracker.app.model.PlannedShift
import com.shifttracker.app.ui.common.CardAction
import com.shifttracker.app.ui.common.LocalFormats
import com.shifttracker.app.ui.common.NoticeCard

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
