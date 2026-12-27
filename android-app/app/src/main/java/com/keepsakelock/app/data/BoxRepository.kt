package com.keepsakelock.app.data

import android.content.Context
import com.keepsakelock.app.model.AppSettings
import com.keepsakelock.app.model.BoxProfile
import com.keepsakelock.app.model.UnlockEvent
import org.json.JSONArray
import org.json.JSONObject

class BoxRepository(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("keepsake_v21_prefs", Context.MODE_PRIVATE)

    fun getBoxes(): MutableList<BoxProfile> {
        val raw = prefs.getString(KEY_BOXES, null)
        if (raw.isNullOrBlank()) {
            val defaults = defaultBoxes()
            saveBoxes(defaults)
            return defaults.toMutableList()
        }
        return try {
            val arr = JSONArray(raw)
            val list = mutableListOf<BoxProfile>()
            for (i in 0 until arr.length()) {
                list.add(BoxProfile.fromJson(arr.getJSONObject(i)))
            }
            list
        } catch (_: Exception) {
            defaultBoxes().toMutableList()
        }
    }

    fun saveBoxes(boxes: List<BoxProfile>) {
        val arr = JSONArray()
        boxes.forEach { arr.put(it.toJson()) }
        prefs.edit().putString(KEY_BOXES, arr.toString()).apply()
    }

    fun upsertBox(box: BoxProfile) {
        val list = getBoxes()
        val idx = list.indexOfFirst { it.uid == box.uid }
        if (idx >= 0) list[idx] = box else list.add(box)
        saveBoxes(list)
    }

    fun deleteBox(uid: String) {
        val list = getBoxes().filterNot { it.uid == uid }
        saveBoxes(list)
    }

    fun markRemotesReturned(uid: String) {
        val list = getBoxes()
        val idx = list.indexOfFirst { it.uid == uid }
        if (idx >= 0) {
            val b = list[idx]
            list[idx] = b.copy(remotesOut = false, snoozedUntilMs = 0L)
            saveBoxes(list)
            addLog(UnlockEvent(boxName = b.name, action = "CHECK-IN", status = "RETURNED"))
        }
    }

    fun snoozeBoxReminder(uid: String, durationMs: Long = 3_600_000L) {
        val list = getBoxes()
        val idx = list.indexOfFirst { it.uid == uid }
        if (idx >= 0) {
            list[idx] = list[idx].copy(snoozedUntilMs = System.currentTimeMillis() + durationMs)
            saveBoxes(list)
        }
    }

    fun getLogs(): MutableList<UnlockEvent> {
        val raw = prefs.getString(KEY_LOGS, null) ?: return mutableListOf()
        return try {
            val arr = JSONArray(raw)
            val list = mutableListOf<UnlockEvent>()
            for (i in 0 until arr.length()) {
                list.add(UnlockEvent.fromJson(arr.getJSONObject(i)))
            }
            list
        } catch (_: Exception) {
            mutableListOf()
        }
    }

    fun addLog(event: UnlockEvent) {
        val list = getLogs()
        list.add(0, event)
        if (list.size > 200) {
            while (list.size > 200) list.removeAt(list.lastIndex)
        }
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        prefs.edit().putString(KEY_LOGS, arr.toString()).apply()
    }

    fun clearLogs() {
        prefs.edit().remove(KEY_LOGS).apply()
    }

    fun getSettings(): AppSettings {
        val raw = prefs.getString(KEY_SETTINGS, null) ?: return AppSettings()
        return try {
            AppSettings.fromJson(JSONObject(raw))
        } catch (_: Exception) {
            AppSettings()
        }
    }

    fun saveSettings(settings: AppSettings) {
        prefs.edit().putString(KEY_SETTINGS, settings.toJson().toString()).apply()
    }

    private fun defaultBoxes(): List<BoxProfile> = listOf(
        BoxProfile(
            uid = "box-1", id = 1,
            name = "Living Room", bleName = "KeepsakeLock-01",
            token = "BOX1-9482", colorHex = "#D4A85F"
        ),
        BoxProfile(
            uid = "box-2", id = 2,
            name = "Master Bedroom", bleName = "KeepsakeLock-02",
            token = "BOX2-4719", colorHex = "#60A5FA"
        )
    )

    companion object {
        private const val KEY_BOXES = "boxes_json"
        private const val KEY_LOGS = "logs_json"
        private const val KEY_SETTINGS = "settings_json"
    }
}
