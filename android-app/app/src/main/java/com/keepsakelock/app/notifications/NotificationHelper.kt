package com.keepsakelock.app.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.keepsakelock.app.R
import com.keepsakelock.app.model.BoxProfile
import com.keepsakelock.app.ui.MainActivity

object NotificationHelper {
    const val CHANNEL_ALERTS = "keepsake_alerts_v21"

    fun ensureChannels(context: Context) {
        val mgr = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ALERTS,
            "Keepsake Box Alerts",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Battery recharge warnings (<= 75%) and evening remotes-out reminders"
        }
        mgr.createNotificationChannel(channel)
    }

    private fun canPost(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return ContextCompat.checkSelfPermission(
                context, Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        }
        return true
    }

    fun showLowBattery(context: Context, box: BoxProfile) {
        if (!canPost(context)) return
        ensureChannels(context)
        val pct = box.effectiveBatteryPct()
        val mvStr = box.lastBatteryMv?.let { String.format(" (%.2fV)", it / 1000.0) } ?: " (est.)"

        val openIntent = PendingIntent.getActivity(
            context, box.uid.hashCode(),
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notif = NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("${box.name}: Battery at $pct%")
            .setContentText("LiPo is at $pct%$mvStr — plug in USB-C to recharge soon.")
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(openIntent)
            .build()

        NotificationManagerCompat.from(context).notify(1000 + (box.uid.hashCode() and 0x3FF), notif)
    }

    fun showRemotesOutReminder(context: Context, box: BoxProfile) {
        if (!canPost(context)) return
        ensureChannels(context)
        val notifId = 2000 + (box.uid.hashCode() and 0x3FF)

        val openIntent = PendingIntent.getActivity(
            context, notifId,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val returnIntent = PendingIntent.getBroadcast(
            context, notifId + 1,
            Intent(context, ReminderActionReceiver::class.java).apply {
                action = ReminderActionReceiver.ACTION_MARK_RETURNED
                putExtra(ReminderActionReceiver.EXTRA_BOX_UID, box.uid)
                putExtra(ReminderActionReceiver.EXTRA_NOTIF_ID, notifId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val snoozeIntent = PendingIntent.getBroadcast(
            context, notifId + 2,
            Intent(context, ReminderActionReceiver::class.java).apply {
                action = ReminderActionReceiver.ACTION_SNOOZE
                putExtra(ReminderActionReceiver.EXTRA_BOX_UID, box.uid)
                putExtra(ReminderActionReceiver.EXTRA_NOTIF_ID, notifId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notif = NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("${box.name}: Remotes still out?")
            .setContentText("Unlocked earlier today with no return check-in yet.")
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(openIntent)
            .addAction(0, "Mark Returned", returnIntent)
            .addAction(0, "Snooze 1 hr", snoozeIntent)
            .build()

        NotificationManagerCompat.from(context).notify(notifId, notif)
    }
}
