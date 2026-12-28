package com.shifttracker.app.plans

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.content.getSystemService
import com.shifttracker.app.OpenRequest
import com.shifttracker.app.model.ReminderKind
import com.shifttracker.app.tracking.runInBackground
import java.time.Duration
import java.time.Instant

/** Whether Android lets the app wake the phone at an exact minute. The user can switch this off. */
fun Context.canRemindOnTime(): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
        getSystemService<AlarmManager>()?.canScheduleExactAlarms() == true

class AndroidReminderAlarm(private val context: Context) : ReminderAlarm {

    override fun set(at: Instant, kind: ReminderKind) {
        val manager = context.getSystemService<AlarmManager>() ?: return
        val time = at.toEpochMilli()
        val intent = dueIntent()
        try {
            when {
                // Without the permission the reminder still comes, but Android may delay it.
                !context.canRemindOnTime() ->
                    manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, time, intent)

                kind == ReminderKind.ALARM ->
                    manager.setAlarmClock(AlarmManager.AlarmClockInfo(time, openApp()), intent)

                else -> manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, time, intent)
            }
        } catch (_: SecurityException) {
            // The permission was withdrawn between the check and the call.
            manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, time, intent)
        }
    }

    override fun cancel() {
        context.getSystemService<AlarmManager>()?.cancel(dueIntent())
    }

    /** A ringing alarm that nobody stops falls silent and leaves an ordinary notification. */
    fun silenceLater(plannedId: Long) {
        context.getSystemService<AlarmManager>()?.setAndAllowWhileIdle(
            AlarmManager.RTC_WAKEUP,
            Instant.now().plus(RINGING_TIME).toEpochMilli(),
            PendingIntent.getBroadcast(
                context,
                0,
                Intent(context, ReminderReceiver::class.java)
                    .setAction(ReminderReceiver.ACTION_SILENCE)
                    .setData(Uri.fromParts("id", plannedId.toString(), null)),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            ),
        )
    }

    private fun dueIntent(): PendingIntent = PendingIntent.getBroadcast(
        context,
        0,
        Intent(context, ReminderReceiver::class.java).setAction(ReminderReceiver.ACTION_DUE),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        OpenRequest.Home.toIntent(context),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private companion object {
        val RINGING_TIME: Duration = Duration.ofMinutes(5)
    }
}

/** A reminder is due, or something happened after which the alarm has to be set again. */
class ReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_SILENCE) {
            val id = intent.data?.schemeSpecificPart?.toLongOrNull() ?: return
            runInBackground(context) { app ->
                val planned = app.plans.get(id) ?: return@runInBackground
                val name = planned.workplaceId?.let { app.database.workplaces().get(it) }?.name
                app.notifications.silenceAlarm(planned, name)
            }
        } else {
            // Due, the clock or time zone was changed, or exact alarms were allowed.
            runInBackground(context) { it.plans.syncReminders() }
        }
    }

    companion object {
        const val ACTION_DUE = "com.shifttracker.app.REMINDER_DUE"
        const val ACTION_SILENCE = "com.shifttracker.app.SILENCE_ALARM"
    }
}
