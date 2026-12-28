package com.shifttracker.app.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.shifttracker.app.AppContainer
import com.shifttracker.app.R
import com.shifttracker.app.tracking.runInBackground
import java.time.Instant

/** The buttons on notifications that do their work without opening the app. */
enum class NotificationAction {
    UNDO_START,
    UNDO_END,
    CONFIRM_END,
    KEEP_WORKING,
    START_FROM_ARRIVAL,
    SWITCH_TO_ARRIVAL,
    DISMISS_ARRIVAL,
    RECORD_VISIT,
    DISMISS_VISIT,
    STOP_ALARM,
}

class NotificationActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = NotificationAction.entries.firstOrNull { it.name == intent.action } ?: return
        val id = intent.getLongExtra(EXTRA_ID, 0)
        val time = intent.getLongExtra(EXTRA_TIME, 0).takeIf { it > 0 }?.let(Instant::ofEpochMilli)
        runInBackground(context) { carryOut(action, id, time, it) }
    }

    private suspend fun carryOut(
        action: NotificationAction,
        id: Long,
        time: Instant?,
        app: AppContainer,
    ) {
        val engine = app.engine
        val notifications = app.notifications
        when (action) {
            NotificationAction.UNDO_START ->
                if (!engine.undoStart(id)) {
                    notifications.clearShift(id)
                    notifications.actionFailed(R.string.undo_start_failed)
                }

            NotificationAction.UNDO_END ->
                if (!engine.undoEnd(id)) {
                    notifications.clearShift(id)
                    notifications.actionFailed(R.string.undo_end_failed)
                }

            NotificationAction.CONFIRM_END -> {
                val ended = engine.confirmEnd(id, time)
                notifications.clearShift(id)
                if (ended != null) {
                    notifications.shiftEnded(ended, quiet = true)
                } else {
                    notifications.actionFailed(R.string.confirm_end_failed)
                }
            }

            NotificationAction.KEEP_WORKING -> {
                engine.keepWorking(id)
                notifications.clearShift(id)
            }

            NotificationAction.START_FROM_ARRIVAL -> {
                val started = engine.startFromArrival(id, time)
                notifications.clearArrival(id)
                if (started != null) {
                    notifications.shiftStarted(started, quiet = true)
                } else {
                    notifications.actionFailed(R.string.start_failed)
                }
            }

            NotificationAction.SWITCH_TO_ARRIVAL -> {
                val started = engine.switchToArrival(id)
                notifications.clearArrival(id)
                if (started != null) {
                    notifications.shiftStarted(started, quiet = true)
                } else {
                    notifications.actionFailed(R.string.switch_failed)
                }
            }

            NotificationAction.DISMISS_ARRIVAL -> {
                engine.dismissArrival(id)
                notifications.clearArrival(id)
            }

            NotificationAction.RECORD_VISIT -> {
                val added = engine.recordVisit(id)
                notifications.clearVisit(id)
                if (added == null) notifications.actionFailed(R.string.visit_failed)
            }

            NotificationAction.DISMISS_VISIT -> {
                engine.dismissVisit(id)
                notifications.clearVisit(id)
            }

            NotificationAction.STOP_ALARM -> notifications.stopAlarm(id)
        }
    }

    companion object {
        const val EXTRA_ID = "id"

        /** The clock time shown on the button, so that exactly this time is saved. */
        const val EXTRA_TIME = "time"
    }
}
