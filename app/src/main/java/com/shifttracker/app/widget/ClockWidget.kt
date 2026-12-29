package com.shifttracker.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import com.shifttracker.app.AppContainer
import com.shifttracker.app.OpenRequest
import com.shifttracker.app.R
import com.shifttracker.app.domain.ScheduleCalendar
import com.shifttracker.app.format.Formats
import com.shifttracker.app.model.Shift
import com.shifttracker.app.tracking.runInBackground
import com.shifttracker.app.ui.home.suggestWorkplace
import kotlinx.coroutines.flow.first
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

/**
 * Clocks in and out from the home screen. A notification confirms each tap and can undo it.
 *
 * The app redraws it whenever the running shift changes, wherever that happened.
 */
class ClockWidget : AppWidgetProvider() {

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            CLOCK_IN -> runInBackground(context) { clockIn(it) }
            CLOCK_OUT -> runInBackground(context) { clockOut(it) }
            else -> super.onReceive(context, intent)
        }
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) =
        runInBackground(context) { app -> draw(context, app.database.shifts().active()) }

    private suspend fun clockIn(app: AppContainer) {
        val now = Instant.now()
        val database = app.database
        val next = ScheduleCalendar.currentOrNext(
            database.schedules().all(),
            now,
            ZoneId.systemDefault(),
            database.plannedShifts().all(),
        )
        val workplaceId = suggestWorkplace(
            database.workplaces().all(),
            app.trackingStatus.status.first().presence,
            next,
            database.shifts().all(),
            now,
        )
        app.engine.clockIn(workplaceId)?.let { app.notifications.shiftStarted(it, quiet = true) }
    }

    private suspend fun clockOut(app: AppContainer) {
        val running = app.database.shifts().active() ?: return
        // The second half of a double tap on "Clock in".
        if (Duration.between(running.start.at, Instant.now()) < DOUBLE_TAP) return
        app.engine.clockOut()?.let { app.notifications.shiftEnded(it, quiet = true) }
    }

    companion object {
        private const val CLOCK_IN = "com.shifttracker.app.CLOCK_IN"
        private const val CLOCK_OUT = "com.shifttracker.app.CLOCK_OUT"
        private val DOUBLE_TAP: Duration = Duration.ofSeconds(3)

        /** Shows [running], or that there is no shift, on every copy of the widget. */
        fun draw(context: Context, running: Shift?) {
            // Null on devices without widgets.
            val manager = AppWidgetManager.getInstance(context) ?: return
            val widget = ComponentName(context, ClockWidget::class.java)
            if (manager.getAppWidgetIds(widget).isEmpty()) return
            manager.updateAppWidget(widget, views(context, running))
        }

        private fun views(context: Context, running: Shift?): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_clock)
            val isRunning = running != null
            views.setViewVisibility(R.id.widget_timer, if (isRunning) View.VISIBLE else View.GONE)
            if (running == null) {
                views.setTextViewText(R.id.widget_title, context.getString(R.string.off_shift))
                views.setViewVisibility(R.id.widget_detail, View.GONE)
                // A hidden timer should not keep ticking.
                views.setChronometer(R.id.widget_timer, SystemClock.elapsedRealtime(), null, false)
            } else {
                views.setTextViewText(
                    R.id.widget_title,
                    running.workplaceName ?: context.getString(R.string.on_shift),
                )
                views.setViewVisibility(R.id.widget_detail, View.VISIBLE)
                views.setTextViewText(
                    R.id.widget_detail,
                    context.getString(
                        R.string.since_time,
                        Formats.of(context).time(running.start.at, running.zone),
                    ),
                )
                val elapsed = Duration.between(running.start.at, Instant.now()).toMillis()
                val base = SystemClock.elapsedRealtime() - elapsed
                views.setChronometer(R.id.widget_timer, base, null, true)
            }
            views.setTextViewText(
                R.id.widget_button,
                context.getString(if (isRunning) R.string.clock_out else R.string.clock_in),
            )
            views.setOnClickPendingIntent(
                R.id.widget_button,
                PendingIntent.getBroadcast(
                    context,
                    0,
                    Intent(context, ClockWidget::class.java)
                        .setAction(if (isRunning) CLOCK_OUT else CLOCK_IN),
                    PendingIntent.FLAG_IMMUTABLE,
                ),
            )
            views.setOnClickPendingIntent(
                android.R.id.background,
                PendingIntent.getActivity(
                    context,
                    0,
                    OpenRequest.Home.toIntent(context),
                    PendingIntent.FLAG_IMMUTABLE,
                ),
            )
            return views
        }
    }
}
