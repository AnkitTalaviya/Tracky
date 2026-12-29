package com.shifttracker.app.ui.home

import android.content.Intent
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.shifttracker.app.R
import com.shifttracker.app.domain.StayRules
import com.shifttracker.app.model.ArrivalReason
import com.shifttracker.app.model.DepartureAction
import com.shifttracker.app.model.PendingEnd
import com.shifttracker.app.model.PendingEndStage
import com.shifttracker.app.model.Shift
import com.shifttracker.app.model.TrackingSettings
import com.shifttracker.app.model.UnansweredVisit
import com.shifttracker.app.model.WaitingArrival
import com.shifttracker.app.model.Workplace
import com.shifttracker.app.ui.Screen
import com.shifttracker.app.ui.common.CardAction
import com.shifttracker.app.ui.common.GroupRow
import com.shifttracker.app.ui.common.LocalFormats
import com.shifttracker.app.ui.common.NoticeCard
import com.shifttracker.app.ui.common.NoticeTone
import com.shifttracker.app.ui.common.RowGroup
import com.shifttracker.app.ui.common.SectionTitle
import com.shifttracker.app.ui.common.appSettingsIntent
import com.shifttracker.app.ui.common.blockerText
import com.shifttracker.app.ui.common.openSafely
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId

/** Everything that waits for the user or for time to pass. The same questions as in notifications. */
@Composable
fun QuestionCards(
    state: HomeState,
    now: Instant,
    viewModel: HomeViewModel,
    onSetEnd: (Long) -> Unit,
    onCustomTime: (CustomQuestion, Long) -> Unit,
    onSwitchFailed: () -> Unit,
) {
    val running = state.running
    val pending = state.pendingEnd
    if (running != null && pending != null) {
        PendingEndCard(running, pending, state.settings, now, viewModel, onCustomTime)
    } else if (running != null && now >= running.overdueAt) {
        NoticeCard(
            title = stringResource(R.string.notification_still_working),
            text = stringResource(
                R.string.overdue_text,
                LocalFormats.current.moment(running.start.at, running.zone, now),
            ),
            tone = NoticeTone.ATTENTION,
            icon = R.drawable.ic_help,
            primary = CardAction(stringResource(R.string.action_set_end_time)) {
                onSetEnd(running.id)
            },
        )
    }
    // While a departure is open, arrivals elsewhere wait until it is settled.
    if (pending == null) {
        state.arrivals.forEach { (workplace, arrival) ->
            if (running == null && arrival.askAt != null) {
                StayCard(workplace, arrival, arrival.askAt, viewModel, onCustomTime)
            } else if (running == null) {
                val start = StayRules.startFor(
                    arrival.arrivedAt,
                    state.settings,
                    ZoneId.systemDefault(),
                    now,
                    state.previousEnd,
                )
                SuggestionCard(workplace, arrival, start, viewModel, onCustomTime)
            } else if (running.workplaceId != workplace.id) {
                SwitchCard(workplace, arrival, running, viewModel, onSwitchFailed)
            }
        }
    }
    state.visits.forEach { (workplace, visit) ->
        VisitCard(workplace, visit, state.settings, now, viewModel, onCustomTime)
    }
}

@Composable
private fun PendingEndCard(
    shift: Shift,
    pending: PendingEnd,
    settings: TrackingSettings,
    now: Instant,
    viewModel: HomeViewModel,
    onCustomTime: (CustomQuestion, Long) -> Unit,
) {
    val formats = LocalFormats.current
    val leftAt = formats.moment(pending.leftAt, shift.zone)
    val end = StayRules.endFor(pending.leftAt, settings, shift.zone, now, shift.start.at)
    val asksBeforeEnding = settings.departureAction == DepartureAction.ASK
    val name = shift.workplaceName ?: stringResource(R.string.no_workplace)
    val inGrace = pending.stage == PendingEndStage.GRACE_PERIOD
    val stillWorking =
        CardAction(stringResource(R.string.action_still_working)) { viewModel.keepWorking(shift.id) }
    val endThen = CardAction(
        stringResource(R.string.action_end_at, formats.moment(end, shift.zone)),
    ) { viewModel.confirmEnd(shift.id, end) }
    val customEnd = CardAction(stringResource(R.string.action_custom_end)) {
        onCustomTime(CustomQuestion.END, shift.id)
    }

    NoticeCard(
        title = when {
            !inGrace -> stringResource(R.string.notification_ask_end, name)
            pending.departureSeen -> stringResource(R.string.left_at, name, leftAt)
            else -> stringResource(R.string.left_unknown, name)
        },
        text = when {
            !pending.departureSeen -> stringResource(R.string.notification_ask_end_unknown_text)
            !inGrace -> stringResource(R.string.notification_ask_end_text, leftAt)
            else -> stringResource(
                if (asksBeforeEnding) R.string.grace_text_ask else R.string.grace_text_auto,
                formats.moment(pending.graceEndsAt, shift.zone),
            )
        },
        tone = NoticeTone.ATTENTION,
        icon = if (inGrace) R.drawable.ic_timer else R.drawable.ic_help,
        primary = if (pending.departureSeen) endThen else customEnd,
        secondary = if (pending.departureSeen) customEnd else stillWorking,
        tertiary = if (pending.departureSeen) stillWorking else null,
    )
}

/** The user is at a workplace, but it is too early to tell whether they are working. */
@Composable
private fun StayCard(
    workplace: Workplace,
    arrival: WaitingArrival,
    askAt: Instant,
    viewModel: HomeViewModel,
    onCustomTime: (CustomQuestion, Long) -> Unit,
) {
    val formats = LocalFormats.current
    val zone = ZoneId.systemDefault()
    NoticeCard(
        title = stringResource(R.string.stay_title, workplace.name),
        text = stringResource(
            if (arrival.reason == ArrivalReason.SCHEDULED) R.string.stay_text_auto
            else R.string.stay_text_ask,
            formats.moment(arrival.arrivedAt, zone),
            formats.moment(askAt, zone),
        ),
        icon = R.drawable.ic_timer,
        primary = CardAction(stringResource(R.string.action_start_shift)) {
            onCustomTime(CustomQuestion.START, workplace.id)
        },
        secondary = CardAction(stringResource(R.string.action_not_working)) {
            viewModel.dismissArrival(workplace.id)
        },
    )
}

@Composable
private fun SuggestionCard(
    workplace: Workplace,
    arrival: WaitingArrival,
    start: Instant,
    viewModel: HomeViewModel,
    onCustomTime: (CustomQuestion, Long) -> Unit,
) {
    val formats = LocalFormats.current
    val zone = ZoneId.systemDefault()
    NoticeCard(
        title = stringResource(R.string.notification_suggest, workplace.name),
        text = stringResource(
            when {
                arrival.uncertain -> R.string.notification_suggest_uncertain
                arrival.reason == ArrivalReason.NO_SCHEDULE ->
                    R.string.notification_suggest_no_schedule

                arrival.reason == ArrivalReason.RECENTLY_STOPPED ->
                    R.string.notification_suggest_recently_stopped

                else -> R.string.notification_suggest_text
            },
            formats.moment(arrival.arrivedAt, zone),
        ),
        tone = NoticeTone.ATTENTION,
        icon = R.drawable.ic_location_on,
        primary = CardAction(
            stringResource(R.string.action_start_at, formats.moment(start, zone)),
        ) { viewModel.startFromArrival(workplace.id, start) },
        secondary = CardAction(stringResource(R.string.action_custom_start)) {
            onCustomTime(CustomQuestion.START, workplace.id)
        },
        tertiary = CardAction(stringResource(R.string.action_not_working)) {
            viewModel.dismissArrival(workplace.id)
        },
    )
}

/** A long stay that ended before the user answered. */
@Composable
private fun VisitCard(
    workplace: Workplace,
    visit: UnansweredVisit,
    settings: TrackingSettings,
    now: Instant,
    viewModel: HomeViewModel,
    onCustomTime: (CustomQuestion, Long) -> Unit,
) {
    val formats = LocalFormats.current
    val zone = ZoneId.systemDefault()
    val scope = rememberCoroutineScope()
    val (start, end) = StayRules.timesFor(visit, settings, zone, now)
    val custom = CardAction(stringResource(R.string.action_custom_times)) {
        onCustomTime(CustomQuestion.VISIT, visit.id)
    }
    val offered = CardAction(
        stringResource(
            R.string.action_add_range,
            formats.time(start, zone),
            formats.time(end, zone),
        ),
    ) { scope.launch { viewModel.recordVisit(visit.id) } }
    val arrivedAt = formats.moment(visit.arrivedAt, zone)
    NoticeCard(
        title = stringResource(R.string.visit_title, workplace.name),
        text = if (visit.departureSeen) {
            stringResource(R.string.visit_text, arrivedAt, formats.moment(visit.leftAt, zone))
        } else {
            stringResource(R.string.visit_text_unknown_end, arrivedAt)
        },
        tone = NoticeTone.ATTENTION,
        icon = R.drawable.ic_help,
        primary = if (visit.departureSeen) offered else custom,
        secondary = if (visit.departureSeen) custom else null,
        tertiary = CardAction(stringResource(R.string.action_not_working)) {
            viewModel.dismissVisit(visit.id)
        },
    )
}

@Composable
private fun SwitchCard(
    workplace: Workplace,
    arrival: WaitingArrival,
    running: Shift,
    viewModel: HomeViewModel,
    onSwitchFailed: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    NoticeCard(
        title = stringResource(R.string.notification_switch, workplace.name),
        text = stringResource(
            R.string.notification_switch_text,
            LocalFormats.current.moment(arrival.arrivedAt, ZoneId.systemDefault()),
            running.workplaceName ?: stringResource(R.string.no_workplace),
        ),
        icon = R.drawable.ic_location_on,
        primary = CardAction(stringResource(R.string.action_switch)) {
            scope.launch { if (!viewModel.switchToArrival(workplace.id)) onSwitchFailed() }
        },
        secondary = CardAction(stringResource(R.string.action_keep_running)) {
            viewModel.dismissArrival(workplace.id)
        },
    )
}

/** Whether tracking works, and the next useful step if it does not. */
@Composable
fun TrackingCards(state: HomeState, open: (Screen) -> Unit) {
    val tracking = state.tracking
    val blocker = tracking.blocker
    when {
        !tracking.enabled && (state.workplaces.isEmpty() || !state.hasSchedules) ->
            FirstSteps(state, open)

        !tracking.enabled -> NoticeCard(
            title = stringResource(R.string.tracking_off),
            text = stringResource(R.string.tracking_off_text),
            icon = R.drawable.ic_location_off,
            primary = CardAction(stringResource(R.string.turn_on)) { open(Screen.TrackingSetup) },
        )

        blocker != null -> NoticeCard(
            title = stringResource(R.string.tracking_blocked),
            text = blockerText(blocker) + " " + stringResource(R.string.use_manual_controls),
            tone = NoticeTone.PROBLEM,
            icon = R.drawable.ic_location_off,
            primary = CardAction(stringResource(R.string.fix_it)) { open(Screen.TrackingSetup) },
        )

        tracking.watched.isEmpty() -> NoticeCard(
            title = stringResource(R.string.tracking_nothing_to_watch),
            text = stringResource(R.string.tracking_nothing_to_watch_text),
            icon = R.drawable.ic_info,
            primary = CardAction(stringResource(R.string.add_workplace)) {
                open(Screen.WorkplaceEditor())
            },
        )

        else -> {
            val names = state.workplaces.filter { it.id in tracking.watched }
            NoticeCard(
                title = stringResource(R.string.tracking_on),
                text = pluralStringResource(
                    R.plurals.watching_workplaces,
                    names.size,
                    names.size,
                    names.firstOrNull()?.name.orEmpty(),
                ),
                icon = R.drawable.ic_check_circle,
                secondary = CardAction(stringResource(R.string.how_it_works)) {
                    open(Screen.HowItWorks)
                },
            )
            if (!state.hasSchedules) {
                NoticeCard(
                    title = stringResource(R.string.no_schedule_yet),
                    text = stringResource(R.string.no_schedule_yet_text),
                    icon = R.drawable.ic_calendar_month,
                    primary = CardAction(stringResource(R.string.add_schedule)) {
                        open(Screen.PlanEditor(repeats = true))
                    },
                )
            }
        }
    }
    if (tracking.enabled) DeviceWarnings(state)
}

@Composable
private fun DeviceWarnings(state: HomeState) {
    val context = LocalContext.current
    if (!state.tracking.readiness.notificationsAllowed) {
        NoticeCard(
            title = stringResource(R.string.notifications_off),
            text = stringResource(R.string.notifications_off_text),
            tone = NoticeTone.ATTENTION,
            icon = R.drawable.ic_notifications_off,
            primary = CardAction(stringResource(R.string.turn_on)) {
                context.openSafely(
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
                )
            },
        )
    }
    if (state.tracking.readiness.backgroundRestricted) {
        NoticeCard(
            title = stringResource(R.string.battery_restricted),
            text = stringResource(R.string.battery_restricted_text),
            tone = NoticeTone.ATTENTION,
            icon = R.drawable.ic_battery_alert,
            primary = CardAction(stringResource(R.string.open_settings)) {
                context.openSafely(appSettingsIntent(context))
            },
        )
    }
}

@Composable
private fun FirstSteps(state: HomeState, open: (Screen) -> Unit) {
    val hasWorkplace = state.workplaces.isNotEmpty()
    SectionTitle(stringResource(R.string.first_steps))
    RowGroup(
        listOf(
            step(R.string.step_workplace, R.string.step_workplace_text, hasWorkplace) {
                open(Screen.WorkplaceEditor())
            },
            step(
                R.string.step_schedule,
                R.string.step_schedule_text,
                done = state.hasSchedules,
                enabled = hasWorkplace,
            ) { open(Screen.PlanEditor(repeats = true)) },
            step(
                R.string.step_tracking,
                R.string.step_tracking_text,
                done = false,
                enabled = hasWorkplace,
            ) { open(Screen.TrackingSetup) },
        ),
    )
}

@Composable
private fun step(
    title: Int,
    text: Int,
    done: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
) = GroupRow(
    title = stringResource(title),
    detail = stringResource(if (done) R.string.step_done else text),
    icon = if (done) R.drawable.ic_check_circle else R.drawable.ic_pending,
    enabled = enabled,
    onClick = if (done) null else onClick,
)
