package com.keepsakelock.app

import android.app.Application
import com.keepsakelock.app.notifications.NotificationHelper
import com.keepsakelock.app.notifications.ReminderWorker

class KeepsakeApp : Application() {
    override fun onCreate() {
        super.onCreate()
        NotificationHelper.ensureChannels(this)
        ReminderWorker.schedule(this)
    }
}
