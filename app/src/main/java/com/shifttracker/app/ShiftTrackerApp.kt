package com.shifttracker.app

import android.app.Application
import android.content.Context
import com.shifttracker.app.widget.ClockWidget
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

class ShiftTrackerApp : Application() {

    val container: AppContainer by lazy { AppContainer(this) }

    @OptIn(FlowPreview::class)
    override fun onCreate() {
        super.onCreate()
        container.notifications.createChannels()
        container.scope.launch {
            container.database.shifts().observeActive().distinctUntilChanged()
                .collect { ClockWidget.draw(this@ShiftTrackerApp, it) }
        }
        container.scope.launch {
            // Every change to the schedule goes on to the co-worker, wherever it was made.
            combine(
                container.workplaces.allSchedules,
                container.workplaces.all,
                container.plans.all,
            ) { _, _, _ -> }.debounce(SHARE_PAUSE_MILLIS).collect { container.shared.push() }
        }
        container.scope.launch {
            combine(
                container.database.shifts().observeAll(),
                container.workplaces.all,
                container.workplaces.allSchedules,
                container.plans.all,
                container.settings.pay,
            ) { _, _, _, _, _ -> }.debounce(SHARE_PAUSE_MILLIS)
                .collect { container.driveBackup.saveSoon() }
        }
    }

    private companion object {
        const val SHARE_PAUSE_MILLIS = 500L
    }
}

val Context.container: AppContainer
    get() = (applicationContext as ShiftTrackerApp).container
