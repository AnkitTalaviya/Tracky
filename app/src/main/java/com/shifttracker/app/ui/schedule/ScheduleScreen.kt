package com.shifttracker.app.ui.schedule

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.shifttracker.app.AppContainer
import com.shifttracker.app.R
import com.shifttracker.app.domain.PlanOverview
import com.shifttracker.app.domain.Plans
import com.shifttracker.app.format.Formats
import com.shifttracker.app.model.Schedule
import com.shifttracker.app.model.Workplace
import com.shifttracker.app.ui.Screen
import com.shifttracker.app.ui.Tab
import com.shifttracker.app.ui.common.CardAction
import com.shifttracker.app.ui.common.ColumnPage
import com.shifttracker.app.ui.common.EmptyState
import com.shifttracker.app.ui.common.GroupRow
import com.shifttracker.app.ui.common.LocalFormats
import com.shifttracker.app.ui.common.PlainCard
import com.shifttracker.app.ui.common.RailColors
import com.shifttracker.app.ui.common.RailSpan
import com.shifttracker.app.ui.common.RowGroup
import com.shifttracker.app.ui.common.SectionTitle
import com.shifttracker.app.ui.common.TimeRail
import com.shifttracker.app.ui.common.appViewModel
import com.shifttracker.app.ui.common.cardContainer
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

data class ScheduleState(
    val schedules: List<Schedule>,
    val workplaces: List<Workplace>,
    val plans: PlanOverview,
) {
    fun nameOf(schedule: Schedule): String =
        workplaces.firstOrNull { it.id == schedule.workplaceId }?.name.orEmpty()
}

class ScheduleViewModel(private val app: AppContainer) : ViewModel() {
    val state = combine(
        app.workplaces.allSchedules,
        app.workplaces.all,
        app.plans.all,
        app.database.shifts().observeAll(),
    ) { schedules, workplaces, planned, shifts ->
        val overview = Plans.overview(planned, shifts, Instant.now(), ZoneId.systemDefault())
        ScheduleState(schedules, workplaces, overview)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun deletePlan(id: Long) {
        app.scope.launch { app.plans.delete(id) }
    }
}

@Composable
fun ScheduleScreen(
    open: (Screen) -> Unit,
    select: (Tab) -> Unit,
    viewModel: ScheduleViewModel = appViewModel(::ScheduleViewModel),
) {
    val current by viewModel.state.collectAsStateWithLifecycle()
    ColumnPage(
        title = stringResource(R.string.tab_schedule),
        spacing = 0,
        actions = {
            if (current?.workplaces?.isNotEmpty() == true) {
                IconButton({ open(Screen.ScheduleEditor()) }) {
                    Icon(painterResource(R.drawable.ic_add), stringResource(R.string.add_schedule))
                }
            }
        },
    ) {
        val state = current ?: return@ColumnPage
        PlannedSection(state, open, viewModel::deletePlan)
        when {
            state.workplaces.isEmpty() -> EmptyState(
                icon = R.drawable.ic_calendar_month,
                title = stringResource(R.string.workplace_first),
                text = stringResource(R.string.workplace_first_text),
                action = CardAction(stringResource(R.string.go_to_workplaces)) {
                    select(Tab.WORKPLACES)
                },
            )

            state.schedules.isEmpty() -> EmptyState(
                icon = R.drawable.ic_calendar_month,
                title = stringResource(R.string.no_schedule_yet),
                text = stringResource(R.string.no_schedule_yet_text),
                action = CardAction(stringResource(R.string.add_schedule)) {
                    open(Screen.ScheduleEditor())
                },
            )

            else -> {
                SectionTitle(stringResource(R.string.repeats_weekly), Modifier.padding(top = 8.dp))
                WeekOverview(state)
                Spacer(Modifier.height(8.dp))
                val formats = LocalFormats.current
                RowGroup(
                    state.schedules.map { schedule ->
                        GroupRow(
                            title = state.nameOf(schedule),
                            detail = formats.weekdays(schedule.days) + "\n" +
                                hours(schedule, formats) + "\n" +
                                autoStartWindow(schedule, formats),
                            onClick = { open(Screen.ScheduleEditor(schedule.id)) },
                        )
                    },
                )
            }
        }
    }
}

@Composable
private fun hours(schedule: Schedule, formats: Formats): String {
    val range = formats.timeRange(schedule.startTime, schedule.endTime)
    return if (schedule.endsNextDay) stringResource(R.string.ends_next_day, range) else range
}

/** "Arrivals from 08:00 to 17:00 start a shift" */
@Composable
fun autoStartWindow(schedule: Schedule, formats: Formats): String {
    val until = schedule.windowAfterMinutes
        ?.let { schedule.startTime.plusMinutes(it.toLong()) } ?: schedule.endTime
    return stringResource(
        R.string.auto_start_window,
        formats.time(schedule.startTime.minusMinutes(schedule.windowBeforeMinutes.toLong())),
        formats.time(until),
    )
}

/** Seven days from midnight to midnight. The part of a night shift after midnight is on the next. */
@Composable
private fun WeekOverview(state: ScheduleState) {
    val formats = LocalFormats.current
    val scheme = MaterialTheme.colorScheme
    val colors = RailColors(scheme.surfaceContainerHighest, scheme.primary, scheme.cardContainer)
    val today = LocalDate.now().dayOfWeek
    val labelSize = MaterialTheme.typography.bodyMedium.fontSize
    val labelWidth = with(LocalDensity.current) { labelSize.toDp() } * 3.2f
    PlainCard {
        formats.weekdays.forEach { day ->
            val starting = state.schedules.filter { day in it.days }
            val description = formats.weekdayInFull(day) + ": " + if (starting.isEmpty()) {
                stringResource(R.string.day_off)
            } else {
                starting.map { state.nameOf(it) + " " + hours(it, formats) }.joinToString()
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .clearAndSetSemantics { contentDescription = description },
                Arrangement.spacedBy(8.dp),
                Alignment.CenterVertically,
            ) {
                Text(
                    formats.weekday(day),
                    Modifier.width(labelWidth),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (day == today) FontWeight.Bold else FontWeight.Normal,
                    maxLines = 1,
                )
                TimeRail(
                    tracks = listOf(RailSpan(0f, 1f)),
                    fills = spansOn(day, state.schedules),
                    colors = colors,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = labelWidth + 8.dp)
                .clearAndSetSemantics {},
            Arrangement.SpaceBetween,
        ) {
            // Large text leaves room for every second label only.
            val step = if (LocalDensity.current.fontScale > 1.3f) 12 else 6
            (0..24 step step).forEach { hour ->
                Text(
                    formats.hour(LocalTime.of(hour % 24, 0)),
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}

internal fun spansOn(day: DayOfWeek, schedules: List<Schedule>): List<RailSpan> = buildList {
    for (schedule in schedules) {
        val start = schedule.startTime.toSecondOfDay() / SECONDS_PER_DAY
        val end = schedule.endTime.toSecondOfDay() / SECONDS_PER_DAY
        if (day in schedule.days) add(RailSpan(start, if (schedule.endsNextDay) 1f else end))
        if (schedule.endsNextDay && day.minus(1) in schedule.days && end > 0f) {
            add(RailSpan(0f, end))
        }
    }
}

private const val SECONDS_PER_DAY = 86_400f
