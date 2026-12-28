package com.shifttracker.app.notifications

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.net.Uri
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.shifttracker.app.OpenRequest
import com.shifttracker.app.R
import com.shifttracker.app.format.Formats
import com.shifttracker.app.model.ArrivalReason
import com.shifttracker.app.model.PendingEnd
import com.shifttracker.app.model.PlannedShift
import com.shifttracker.app.model.ReminderKind
import com.shifttracker.app.model.Shift
import com.shifttracker.app.model.ShiftTime
import com.shifttracker.app.model.TimeSource
import com.shifttracker.app.model.TrackingBlocker
import com.shifttracker.app.model.UnansweredVisit
import com.shifttracker.app.model.WaitingArrival
import com.shifttracker.app.model.Workplace
import com.shifttracker.app.plans.AlarmActivity
import com.shifttracker.app.plans.AndroidReminderAlarm
import com.shifttracker.app.plans.ReminderNotifier
import com.shifttracker.app.tracking.ShiftNotifier
import com.shifttracker.app.tracking.TrackingNotifier
import com.shifttracker.app.ui.home.CustomQuestion
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.Instant
import java.time.ZoneId

/**
 * All notifications of the app.
 *
 * Nothing depends on them being seen: every question asked here is also on the Home screen, so the
 * app stays usable when notifications are turned off.
 */
class AppNotifications(private val context: Context) : 
    ShiftNotifier, TrackingNotifier, ReminderNotifier {

    private val manager = NotificationManagerCompat.from(context)
    private val mutableRinging = MutableStateFlow<Long?>(null)

    /** ID of the planned shift whose alarm is ringing. */
    val ringing = mutableRinging.asStateFlow()

    fun createChannels() {
        manager.createNotificationChannelsCompat(
            Channel.entries.map { channel ->
                NotificationChannelCompat.Builder(channel.id, channel.importance)
                    .setName(context.getString(channel.title))
                    .setDescription(context.getString(channel.description))
                    .build()
            } + NotificationChannelCompat.Builder(ALARMS, NotificationManager.IMPORTANCE_HIGH)
                .setName(context.getString(R.string.channel_alarms))
                .setDescription(context.getString(R.string.channel_alarms_description))
                // Follows the alarm volume and also rings when the phone is silent.
                .setSound(
                    Settings.System.DEFAULT_ALARM_ALERT_URI,
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
                .setVibrationEnabled(true)
                .setVibrationPattern(ALARM_VIBRATION)
                .build(),
        )
    }

    // ---- Shifts ----

    override fun shiftStarted(shift: Shift) = shiftStarted(shift, quiet = false)

    /** @param quiet true when it only confirms what the user just tapped in a notification. */
    fun shiftStarted(shift: Shift, quiet: Boolean) {
        val time = timeWithSource(shift.start, shift.zone)
        val text =
            if (shift.start.needsReview) string(R.string.notification_time_uncertain, time) else time
        show(
            tag = shiftTag(shift.id),
            channel = Channel.UPDATES,
            title = string(R.string.notification_started, nameOf(shift)),
            text = text,
            opens = OpenRequest.Shift(shift.id),
            quiet = quiet,
            actions = listOf(
                action(R.string.action_undo, NotificationAction.UNDO_START, shift.id),
                openAction(R.string.action_edit, OpenRequest.Shift(shift.id)),
            ),
        )
    }

    override fun shiftEnded(shift: Shift) = shiftEnded(shift, quiet = false)

    fun shiftEnded(shift: Shift, quiet: Boolean) {
        val end = shift.end ?: return
        val duration = shift.duration(end.at)?.let(formats()::duration).orEmpty()
        show(
            tag = shiftTag(shift.id),
            channel = Channel.UPDATES,
            title = string(R.string.notification_ended, nameOf(shift)),
            text = string(
                R.string.notification_ended_text,
                timeWithSource(end, shift.zone),
                duration,
            ),
            opens = OpenRequest.Shift(shift.id),
            quiet = quiet,
            actions = listOf(
                action(R.string.action_undo, NotificationAction.UNDO_END, shift.id),
                openAction(R.string.action_edit, OpenRequest.Shift(shift.id)),
            ),
        )
    }

    override fun shiftResumed(shift: Shift) = show(
        tag = shiftTag(shift.id),
        channel = Channel.UPDATES,
        title = string(R.string.notification_resumed, nameOf(shift)),
        text = string(R.string.notification_resumed_text),
        opens = OpenRequest.Home,
    )

    override fun askWhetherShiftEnded(shift: Shift, pendingEnd: PendingEnd, end: Instant) {
        val leftAt = formats().moment(pendingEnd.leftAt, shift.zone)
        val customEnd = openAction(
            R.string.action_custom_end,
            OpenRequest.CustomTime(CustomQuestion.END, shift.id),
        )
        show(
            tag = shiftTag(shift.id),
            channel = Channel.QUESTIONS,
            title = string(R.string.notification_ask_end, nameOf(shift)),
            text = if (pendingEnd.departureSeen) {
                string(R.string.notification_ask_end_text, leftAt)
            } else {
                string(R.string.notification_ask_end_unknown_text)
            },
            opens = OpenRequest.Home,
            actions = if (pendingEnd.departureSeen) {
                val offered = NotificationCompat.Action(
                    0,
                    string(R.string.action_end_at, formats().moment(end, shift.zone)),
                    actionIntent(NotificationAction.CONFIRM_END, shift.id, end),
                )
                listOf(offered, customEnd)
            } else {
                val stillWorking =
                    action(R.string.action_still_working, NotificationAction.KEEP_WORKING, shift.id)
                listOf(customEnd, stillWorking)
            },
        )
    }

    override fun askIfStillWorking(shift: Shift) = show(
        tag = shiftTag(shift.id),
        channel = Channel.QUESTIONS,
        title = string(R.string.notification_still_working),
        text = string(
            R.string.notification_still_working_text,
            nameOf(shift),
            formats().moment(shift.start.at, shift.zone),
        ),
        opens = OpenRequest.Home,
        actions = listOf(
            action(R.string.action_still_working, NotificationAction.KEEP_WORKING, shift.id),
            openAction(R.string.action_set_end_time, OpenRequest.Shift(shift.id)),
        ),
    )

    override fun clearShift(shiftId: Long) = manager.cancel(shiftTag(shiftId), ID)

    // ---- Arrivals ----

    override fun suggestStart(workplace: Workplace, arrival: WaitingArrival, start: Instant) {
        val arrivedAt = formats().moment(arrival.arrivedAt, ZoneId.systemDefault())
        val text = when {
            arrival.uncertain -> R.string.notification_suggest_uncertain
            arrival.reason == ArrivalReason.NO_SCHEDULE -> R.string.notification_suggest_no_schedule
            arrival.reason == ArrivalReason.RECENTLY_STOPPED ->
                R.string.notification_suggest_recently_stopped

            else -> R.string.notification_suggest_text
        }
        show(
            tag = arrivalTag(workplace.id),
            channel = Channel.QUESTIONS,
            title = string(R.string.notification_suggest, workplace.name),
            text = string(text, arrivedAt),
            opens = OpenRequest.Home,
            actions = listOf(
                NotificationCompat.Action(
                    0,
                    string(
                        R.string.action_start_at,
                        formats().moment(start, ZoneId.systemDefault()),
                    ),
                    actionIntent(NotificationAction.START_FROM_ARRIVAL, workplace.id, start),
                ),
                openAction(
                    R.string.action_custom_start,
                    OpenRequest.CustomTime(CustomQuestion.START, workplace.id),
                ),
            ),
        )
    }

    override fun askAboutVisit(
        workplace: Workplace,
        visit: UnansweredVisit,
        start: Instant,
        end: Instant,
    ) {
        val zone = ZoneId.systemDefault()
        val formats = formats()
        val customTimes = openAction(
            R.string.action_custom_times,
            OpenRequest.CustomTime(CustomQuestion.VISIT, visit.id),
        )
        val arrivedAt = formats.moment(visit.arrivedAt, zone)
        show(
            tag = visitTag(visit.id),
            channel = Channel.QUESTIONS,
            title = string(R.string.visit_title, workplace.name),
            text = if (visit.departureSeen) {
                string(R.string.visit_text, arrivedAt, formats.moment(visit.leftAt, zone))
            } else {
                string(R.string.visit_text_unknown_end, arrivedAt)
            },
            opens = OpenRequest.Home,
            actions = if (visit.departureSeen) {
                val offered = string(
                    R.string.action_add_range,
                    formats.time(start, zone),
                    formats.time(end, zone),
                )
                listOf(
                    NotificationCompat.Action(
                        0,
                        offered,
                        actionIntent(NotificationAction.RECORD_VISIT, visit.id),
                    ),
                    customTimes,
                )
            } else {
                listOf(
                    customTimes,
                    action(
                        R.string.action_not_working,
                        NotificationAction.DISMISS_VISIT,
                        visit.id,
                    ),
                )
            },
        )
    }

    override fun clearVisit(visitId: Long) = manager.cancel(visitTag(visitId), ID)

    override fun otherShiftRunning(workplace: Workplace, arrival: WaitingArrival, running: Shift) {
        val arrivedAt = formats().moment(arrival.arrivedAt, ZoneId.systemDefault())
        if (running.workplaceId == workplace.id) {
            show(
                tag = arrivalTag(workplace.id),
                channel = Channel.QUESTIONS,
                title = string(R.string.notification_forgotten, nameOf(running)),
                text = string(
                    R.string.notification_forgotten_text,
                    arrivedAt,
                    formats().moment(running.start.at, running.zone),
                ),
                opens = OpenRequest.Home,
                actions = listOf(
                    openAction(R.string.action_set_end_time, OpenRequest.Shift(running.id)),
                    action(
                        R.string.action_still_working,
                        NotificationAction.KEEP_WORKING,
                        running.id,
                    ),
                ),
            )
            return
        }
        show(
            tag = arrivalTag(workplace.id),
            channel = Channel.QUESTIONS,
            title = string(R.string.notification_switch, workplace.name),
            text = string(R.string.notification_switch_text, arrivedAt, nameOf(running)),
            opens = OpenRequest.Home,
            actions = listOf(
                action(
                    R.string.action_switch,
                    NotificationAction.SWITCH_TO_ARRIVAL,
                    workplace.id,
                ),
                action(
                    R.string.action_keep_running,
                    NotificationAction.DISMISS_ARRIVAL,
                    workplace.id,
                ),
            ),
        )
    }

    override fun clearArrival(workplaceId: Long) = manager.cancel(arrivalTag(workplaceId), ID)

    /** The situation changed before the user tapped, so the action no longer made sense. */
    fun actionFailed(@StringRes reason: Int) = show(
        tag = TAG_FAILED,
        channel = Channel.UPDATES,
        title = string(R.string.notification_action_failed),
        text = string(reason),
        opens = OpenRequest.Home,
    )

    // ---- Planned shifts ----

    override fun remind(planned: PlannedShift, workplaceName: String?) {
        if (planned.reminderKind == ReminderKind.ALARM) {
            ring(planned, workplaceName)
        } else {
            show(
                tag = planTag(planned.id),
                channel = Channel.REMINDERS,
                title = reminderTitle(workplaceName),
                text = reminderText(planned),
                opens = OpenRequest.Home,
            )
        }
    }

    override fun clearReminder(plannedId: Long) {
        manager.cancel(planTag(plannedId), ID)
        if (mutableRinging.value == plannedId) mutableRinging.value = null
    }

    // Checked right here. Lint only recognises a direct permission check.
    @SuppressLint("MissingPermission")
    private fun ring(planned: PlannedShift, workplaceName: String?) {
        if (!manager.areNotificationsEnabled()) return
        val title = reminderTitle(workplaceName)
        val text = reminderText(planned)
        val stop = actionIntent(NotificationAction.STOP_ALARM, planned.id)
        val fullScreen = PendingIntent.getActivity(
            context,
            0,
            AlarmActivity.intent(context, title, text),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, ALARMS)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(context.getColor(R.color.brand))
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setContentIntent(openIntent(OpenRequest.Home))
            .setAutoCancel(true)
            .setDeleteIntent(stop)
            // Android shows it only on a locked phone. Otherwise the notification pops up.
            .setFullScreenIntent(fullScreen, true)
            .addAction(NotificationCompat.Action(0, string(R.string.action_stop), stop))
            .build()
        // Repeats the sound until the notification is gone.
        notification.flags = notification.flags or Notification.FLAG_INSISTENT
        mutableRinging.value = planned.id
        manager.notify(planTag(planned.id), ID, notification)
        AndroidReminderAlarm(context).silenceLater(planned.id)
    }

    fun stopAlarm(plannedId: Long? = mutableRinging.value) {
        plannedId?.let(::clearReminder)
    }

    /** Nobody stopped the alarm. An ordinary notification stays behind. */
    fun silenceAlarm(planned: PlannedShift, workplaceName: String?) {
        val isShown = manager.activeNotifications.any {
            it.tag == planTag(planned.id) && it.notification.channelId == ALARMS
        }
        if (!isShown) return
        clearReminder(planned.id)
        show(
            tag = planTag(planned.id),
            channel = Channel.REMINDERS,
            title = reminderTitle(workplaceName),
            text = reminderText(planned),
            opens = OpenRequest.Home,
            quiet = true,
        )
    }

    private fun reminderTitle(workplaceName: String?): String =
        workplaceName?.let { string(R.string.reminder_title_at, it) }
            ?: string(R.string.reminder_title)

    private fun reminderText(planned: PlannedShift): String {
        val formats = formats()
        val time = string(
            R.string.day_and_time,
            formats.relativeDay(planned.date),
            formats.timeRange(planned.startTime, planned.endTime),
        )
        return if (planned.notes.isBlank()) time else time + "\n" + planned.notes
    }

    // ---- Tracking ----

    override fun trackingInterrupted(blocker: TrackingBlocker) = show(
        tag = TAG_TRACKING,
        channel = Channel.PROBLEMS,
        title = string(R.string.notification_paused),
        text = string(
            when (blocker) {
                TrackingBlocker.PLAY_SERVICES -> R.string.notification_paused_play_services
                TrackingBlocker.LOCATION_PERMISSION -> R.string.notification_paused_permission
                TrackingBlocker.PRECISE_LOCATION -> R.string.notification_paused_precise
                TrackingBlocker.BACKGROUND_LOCATION -> R.string.notification_paused_background
                TrackingBlocker.LOCATION_OFF -> R.string.notification_paused_location_off
                TrackingBlocker.REGISTRATION_FAILED -> R.string.notification_paused_failed
            },
        ),
        opens = OpenRequest.TrackingSetup,
    )

    override fun trackingRestored() = manager.cancel(TAG_TRACKING, ID)

    fun clearAll() {
        manager.cancelAll()
        mutableRinging.value = null
    }

    // ---- Building blocks ----

    // Checked right here. Lint only recognises a direct permission check.
    @SuppressLint("MissingPermission")
    private fun show(
        tag: String,
        channel: Channel,
        title: String,
        text: String,
        opens: OpenRequest,
        quiet: Boolean = false,
        actions: List<NotificationCompat.Action> = emptyList(),
    ) {
        if (!manager.areNotificationsEnabled()) return
        val notification = NotificationCompat.Builder(context, channel.id)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(context.getColor(R.color.brand))
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(openIntent(opens))
            .setAutoCancel(true)
            .setSilent(quiet)
            .apply { actions.forEach(::addAction) }
            .build()
        manager.notify(tag, ID, notification)
    }

    private fun action(@StringRes label: Int, action: NotificationAction, id: Long) =
        NotificationCompat.Action(0, string(label), actionIntent(action, id))

    private fun openAction(@StringRes label: Int, request: OpenRequest) =
        NotificationCompat.Action(0, string(label), openIntent(request))

    private fun actionIntent(
        action: NotificationAction,
        id: Long,
        time: Instant? = null,
    ): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            0,
            Intent(context, NotificationActionReceiver::class.java)
                .setAction(action.name)
                // Extras do not tell pending intents apart, but data does.
                .setData(Uri.fromParts("id", id.toString(), null))
                .putExtra(NotificationActionReceiver.EXTRA_ID, id)
                .putExtra(NotificationActionReceiver.EXTRA_TIME, time?.toEpochMilli() ?: 0),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    /** Opens the activity directly. Android forbids going through a receiver first. */
    private fun openIntent(request: OpenRequest): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        request.toIntent(context)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun timeWithSource(time: ShiftTime, zone: ZoneId): String {
        val clockTime = formats().moment(time.at, zone)
        return when (time.source) {
            TimeSource.AUTOMATIC -> string(R.string.notification_time_estimated, clockTime)
            TimeSource.MANUAL -> clockTime
        }
    }

    private fun nameOf(shift: Shift): String = shift.workplaceName ?: string(R.string.no_workplace)

    /** Created each time, because the user may switch language or clock style while the app runs. */
    private fun formats() = Formats.of(context)

    private fun string(@StringRes id: Int, vararg arguments: Any): String =
        context.getString(id, *arguments)

    private enum class Channel(
        val id: String,
        val importance: Int,
        @param:StringRes val title: Int,
        @param:StringRes val description: Int,
    ) {
        UPDATES(
            "shift_updates",
            NotificationManager.IMPORTANCE_DEFAULT,
            R.string.channel_updates,
            R.string.channel_updates_description,
        ),
        QUESTIONS(
            "shift_questions",
            NotificationManager.IMPORTANCE_HIGH,
            R.string.channel_questions,
            R.string.channel_questions_description,
        ),
        REMINDERS(
            "shift_reminders",
            NotificationManager.IMPORTANCE_HIGH,
            R.string.channel_reminders,
            R.string.channel_reminders_description,
        ),
        PROBLEMS(
            "tracking_problems",
            NotificationManager.IMPORTANCE_DEFAULT,
            R.string.channel_problems,
            R.string.channel_problems_description,
        ),
    }

    private companion object {
        const val ID = 1
        const val ALARMS = "shift_alarms"
        const val TAG_TRACKING = "tracking"
        val ALARM_VIBRATION = longArrayOf(0, 600, 400, 600, 1_000)
        const val TAG_FAILED = "failed"

        // One notification per shift and per workplace, so a newer message replaces the older one.
        fun shiftTag(shiftId: Long) = "shift-$shiftId"
        fun arrivalTag(workplaceId: Long) = "arrival-$workplaceId"
        fun visitTag(visitId: Long) = "visit-$visitId"
        fun planTag(plannedId: Long) = "plan-$plannedId"
    }
}
