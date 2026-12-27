package com.keepsakelock.app.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat
import com.keepsakelock.app.data.BoxRepository

class ReminderActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val uid = intent.getStringExtra(EXTRA_BOX_UID) ?: return
        val notifId = intent.getIntExtra(EXTRA_NOTIF_ID, -1)
        val repo = BoxRepository(context)

        when (intent.action) {
            ACTION_MARK_RETURNED -> repo.markRemotesReturned(uid)
            ACTION_SNOOZE -> repo.snoozeBoxReminder(uid, 3_600_000L)
        }
        if (notifId >= 0) {
            NotificationManagerCompat.from(context).cancel(notifId)
        }
    }

    companion object {
        const val ACTION_MARK_RETURNED = "com.keepsakelock.app.ACTION_MARK_RETURNED"
        const val ACTION_SNOOZE = "com.keepsakelock.app.ACTION_SNOOZE"
        const val EXTRA_BOX_UID = "extra_box_uid"
        const val EXTRA_NOTIF_ID = "extra_notif_id"
    }
}
