package com.shifttracker.app.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shifttracker.app.R
import com.shifttracker.app.domain.Occurrence
import com.shifttracker.app.domain.PayRates
import com.shifttracker.app.model.Shift
import com.shifttracker.app.ui.common.DropdownField
import com.shifttracker.app.ui.common.LocalFormats
import com.shifttracker.app.ui.common.RailColors
import com.shifttracker.app.ui.common.RailSpan
import com.shifttracker.app.ui.common.SourceLabel
import com.shifttracker.app.ui.common.TimeRail
import com.shifttracker.app.ui.common.cardContainer
import com.shifttracker.app.ui.common.rememberNow
import com.shifttracker.app.ui.theme.LocalShiftPanelColors
import com.shifttracker.app.ui.theme.figures
import com.shifttracker.app.ui.theme.timer
import java.time.Duration
import java.time.Instant

const val CLOCK_BUTTON_TAG = "clock-button"

@Composable
fun OffShiftPanel(
    state: HomeState,
    now: Instant,
    workplaceId: Long?,
    onChooseWorkplace: (Long?) -> Unit,
    onClockIn: () -> Unit,
) {
    Panel(MaterialTheme.colorScheme.cardContainer, MaterialTheme.colorScheme.onSurface) {
        Text(stringResource(R.string.off_shift), style = MaterialTheme.typography.headlineMedium)
        NextShift(state, now)
        if (state.workplaces.isNotEmpty()) {
            val none = stringResource(R.string.no_workplace)
            DropdownField(
                label = stringResource(R.string.clock_in_at_workplace),
                options = state.workplaces.map { it.id } + null,
                selected = workplaceId,
                text = { id -> state.workplace(id)?.name ?: none },
                onSelect = onChooseWorkplace,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        ClockButton(
            label = stringResource(R.string.clock_in),
            icon = R.drawable.ic_play_arrow,
            container = MaterialTheme.colorScheme.primary,
            content = MaterialTheme.colorScheme.onPrimary,
            onClick = onClockIn,
        )
    }
}

@Composable
private fun NextShift(state: HomeState, now: Instant) {
    val next = state.nextShift
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    if (next == null) {
        Text(
            stringResource(R.string.nothing_scheduled),
            style = MaterialTheme.typography.bodyLarge,
            color = muted,
        )
        return
    }
    val formats = LocalFormats.current
    val name = state.workplace(next.workplaceId)?.name
    val label = if (next.start <= now) R.string.scheduled_now_at else R.string.next_shift_at
    val plainLabel = if (next.start <= now) R.string.scheduled_now else R.string.next_shift
    Column {
        Text(
            if (name != null) stringResource(label, name) else stringResource(plainLabel),
            style = MaterialTheme.typography.bodyLarge,
            color = muted,
        )
        Text(
            stringResource(
                R.string.day_and_time,
                formats.relativeDay(next.date),
                formats.timeRange(next.startTime, next.endTime),
            ),
            style = MaterialTheme.typography.figures,
        )
    }
}

@Composable
fun OnShiftPanel(
    shift: Shift,
    schedule: Occurrence?,
    rates: PayRates,
    onEdit: () -> Unit,
    onClockOut: () -> Unit,
) {
    val colors = LocalShiftPanelColors.current
    val formats = LocalFormats.current
    val now by rememberNow(Duration.ofSeconds(1))
    val elapsed = Duration.between(shift.start.at, now).coerceAtLeast(Duration.ZERO)

    Panel(colors.container, colors.content) {
        Column {
            Text(
                shift.workplaceName?.let { stringResource(R.string.on_shift_at, it) }
                    ?: stringResource(R.string.on_shift),
                style = MaterialTheme.typography.titleLarge,
            )
            val spoken = stringResource(R.string.elapsed_time, formats.spokenDuration(elapsed))
            Text(
                "%d:%02d:%02d".format(
                    elapsed.toHours(),
                    elapsed.toMinutes() % 60,
                    elapsed.seconds % 60,
                ),
                Modifier
                    .fillMaxWidth()
                    .semantics { contentDescription = spoken },
                maxLines = 1,
                autoSize = TextAutoSize.StepBased(minFontSize = 32.sp, maxFontSize = 76.sp),
                style = MaterialTheme.typography.timer,
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                stringResource(R.string.since_time, formats.moment(shift.start.at, shift.zone, now)),
                style = MaterialTheme.typography.bodyLarge,
            )
            rates.payOf(shift, now)?.let {
                Text(
                    stringResource(R.string.pay_so_far, formats.money(it, rates.currency)),
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            SourceLabel(shift.start.source, color = colors.mutedContent)
            if (shift.start.needsReview) {
                Text(
                    stringResource(R.string.start_uncertain),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        if (schedule != null) {
            ScheduleRail(shift, schedule, now)
        }
        ClockButton(
            label = stringResource(R.string.clock_out),
            icon = R.drawable.ic_stop,
            container = colors.fill,
            content = colors.container,
            onClick = onClockOut,
        )
        TextButton(
            onClick = onEdit,
            modifier = Modifier.align(Alignment.CenterHorizontally),
            colors = ButtonDefaults.textButtonColors(contentColor = colors.content),
        ) { Text(stringResource(R.string.edit_this_shift)) }
    }
}

/** How much of the scheduled shift is done. */
@Composable
private fun ScheduleRail(shift: Shift, schedule: Occurrence, now: Instant) {
    val colors = LocalShiftPanelColors.current
    val formats = LocalFormats.current
    val left = minOf(schedule.start, shift.start.at)
    val right = maxOf(schedule.end, now)
    val length = Duration.between(left, right).toMillis().coerceAtLeast(1)
    fun position(time: Instant) = Duration.between(left, time).toMillis() / length.toFloat()

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            stringResource(
                R.string.scheduled_range,
                formats.time(schedule.start, shift.zone),
                formats.time(schedule.end, shift.zone),
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.mutedContent,
        )
        TimeRail(
            tracks = listOf(RailSpan(position(schedule.start), position(schedule.end))),
            fills = listOf(
                RailSpan(
                    position(shift.start.at),
                    position(maxOf(now, shift.start.at)),
                    fromSource = shift.start.source,
                ),
            ),
            colors = RailColors(colors.track, colors.fill, colors.container),
            thickness = 8.dp,
        )
    }
}

@Composable
private fun Panel(container: Color, content: Color, body: @Composable ColumnScope.() -> Unit) {
    Surface(
        Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = container,
        contentColor = content,
    ) {
        Column(Modifier.padding(20.dp), Arrangement.spacedBy(16.dp), content = body)
    }
}

@Composable
private fun ClockButton(
    label: String,
    icon: Int,
    container: Color,
    content: Color,
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 88.dp)
            .testTag(CLOCK_BUTTON_TAG),
        shape = MaterialTheme.shapes.extraLarge,
        colors = ButtonDefaults.buttonColors(container, content),
    ) {
        Row(Modifier, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Icon(painterResource(icon), contentDescription = null, Modifier.size(32.dp))
            Text(label, style = MaterialTheme.typography.headlineMedium)
        }
    }
}
