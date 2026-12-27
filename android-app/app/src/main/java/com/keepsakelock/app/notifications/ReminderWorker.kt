package com.keepsakelock.app.notifications

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.keepsakelock.app.data.BoxRepository
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

class ReminderWorker(
    appContext: Context,
    params: WorkerParameters
) : Worker(appContext, params) {

    override fun doWork(): Result {
        evaluateAndNotify(applicationContext)
        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "keepsake_reminder_worker_v21"

        fun schedule(context: Context) {
            val req = PeriodicWorkRequestBuilder<ReminderWorker>(15, TimeUnit.MINUTES).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                req
            )
        }

        fun evaluateAndNotify(context: Context) {
            val repo = BoxRepository(context)
            val settings = repo.getSettings()
            val boxes = repo.getBoxes()
            val now = System.currentTimeMillis()
            val cal = Calendar.getInstance()
            val nowMin = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
            val cutoffMin = parseHm(settings.eveningCutoff, 20 * 60 + 30)
            val quietMin = parseHm(settings.quietStart, 22 * 60 + 30)
            val todayKey = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(now))

            val inQuietHours = (nowMin >= quietMin) || (nowMin < 7 * 60)
            var changed = false

            for (i in boxes.indices) {
                var box = boxes[i]

                // 1. Battery <= threshold warning (at most once per 24h per box)
                val pct = box.effectiveBatteryPct()
                if (pct <= settings.warnBatteryPct && (now - box.lastBatAlertAt) > 86_400_000L && !inQuietHours) {
                    NotificationHelper.showLowBattery(context, box)
                    box = box.copy(lastBatAlertAt = now)
                    boxes[i] = box
                    changed = true
                }

                // 2. Evening "Opened earlier, never returned" heuristic
                if (box.remotesOut && !inQuietHours && nowMin >= cutoffMin &&
                    now >= box.snoozedUntilMs && box.lastRemotesAlertDay != todayKey
                ) {
                    NotificationHelper.showRemotesOutReminder(context, box)
                    box = box.copy(lastRemotesAlertDay = todayKey)
                    boxes[i] = box
                    changed = true
                }
            }
            if (changed) repo.saveBoxes(boxes)
        }

        private fun parseHm(hm: String, fallback: Int): Int {
            val parts = hm.split(":")
            if (parts.size != 2) return fallback
            val h = parts[0].toIntOrNull() ?: return fallback
            val m = parts[1].toIntOrNull() ?: return fallback
            return (h.coerceIn(0, 23) * 60) + m.coerceIn(0, 59)
        }
    }
}
