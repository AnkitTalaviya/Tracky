package com.shifttracker.app

import android.app.Application
import android.content.Context

class ShiftTrackerApp : Application() {

    val container: AppContainer by lazy { AppContainer(this) }

    override fun onCreate() {
        super.onCreate()
        container.notifications.createChannels()
    }
}

val Context.container: AppContainer
    get() = (applicationContext as ShiftTrackerApp).container
