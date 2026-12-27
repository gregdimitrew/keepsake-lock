package com.keepsakelock.app.model

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.util.UUID

data class BoxProfile(
    val uid: String = "box-${UUID.randomUUID().toString().take(8)}",
    val id: Int = 1,
    val name: String,
    val bleName: String,
    val token: String,
    val colorHex: String = "#D4A85F",
    val lastBatteryPct: Int? = null,
    val lastBatteryMv: Int? = null,
    val unlockCount: Int = 0,
    val lastResetAt: Long = System.currentTimeMillis(),
    val lastUnlockAt: Long? = null,
    val lastSyncAt: Long? = null,
    val remotesOut: Boolean = false,
    val snoozedUntilMs: Long = 0L,
    val lastBatAlertAt: Long = 0L,
    val lastRemotesAlertDay: String = ""
) {
    fun effectiveBatteryPct(): Int {
        if (lastBatteryPct != null) return lastBatteryPct.coerceIn(0, 100)
        val days = ((System.currentTimeMillis() - lastResetAt).coerceAtLeast(0L)) / 86_400_000.0
        val drain = days * 0.6 + unlockCount * 0.05
        return (100.0 - drain).toInt().coerceIn(0, 100)
    }

    fun isRealAdc(): Boolean = lastBatteryPct != null

    fun toJson(): JSONObject = JSONObject().apply {
        put("uid", uid)
        put("id", id)
        put("name", name)
        put("bleName", bleName)
        put("token", token)
        put("colorHex", colorHex)
        if (lastBatteryPct != null) put("lastBatteryPct", lastBatteryPct)
        if (lastBatteryMv != null) put("lastBatteryMv", lastBatteryMv)
        put("unlockCount", unlockCount)
        put("lastResetAt", lastResetAt)
        if (lastUnlockAt != null) put("lastUnlockAt", lastUnlockAt)
        if (lastSyncAt != null) put("lastSyncAt", lastSyncAt)
        put("remotesOut", remotesOut)
        put("snoozedUntilMs", snoozedUntilMs)
        put("lastBatAlertAt", lastBatAlertAt)
        put("lastRemotesAlertDay", lastRemotesAlertDay)
    }

    companion object {
        fun fromJson(o: JSONObject): BoxProfile = BoxProfile(
            uid = o.optString("uid", "box-${UUID.randomUUID().toString().take(8)}"),
            id = o.optInt("id", 1),
            name = o.optString("name", "Keepsake Box"),
            bleName = o.optString("bleName", "KeepsakeLock-01"),
            token = o.optString("token", "BOX1-9482"),
            colorHex = o.optString("colorHex", "#D4A85F"),
            lastBatteryPct = if (o.has("lastBatteryPct") && !o.isNull("lastBatteryPct")) o.optInt("lastBatteryPct") else null,
            lastBatteryMv = if (o.has("lastBatteryMv") && !o.isNull("lastBatteryMv")) o.optInt("lastBatteryMv") else null,
            unlockCount = o.optInt("unlockCount", 0),
            lastResetAt = o.optLong("lastResetAt", System.currentTimeMillis()),
            lastUnlockAt = if (o.has("lastUnlockAt") && !o.isNull("lastUnlockAt")) o.optLong("lastUnlockAt") else null,
            lastSyncAt = if (o.has("lastSyncAt") && !o.isNull("lastSyncAt")) o.optLong("lastSyncAt") else null,
            remotesOut = o.optBoolean("remotesOut", false),
            snoozedUntilMs = o.optLong("snoozedUntilMs", 0L),
            lastBatAlertAt = o.optLong("lastBatAlertAt", 0L),
            lastRemotesAlertDay = o.optString("lastRemotesAlertDay", "")
        )
    }
}

data class UnlockEvent(
    val timestampMs: Long = System.currentTimeMillis(),
    val boxName: String,
    val action: String,
    val status: String,
    val source: String = "ANDROID"
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("ts", timestampMs)
        put("boxName", boxName)
        put("action", action)
        put("status", status)
        put("source", source)
    }

    companion object {
        fun fromJson(o: JSONObject): UnlockEvent = UnlockEvent(
            timestampMs = o.optLong("ts", System.currentTimeMillis()),
            boxName = o.optString("boxName", "Box"),
            action = o.optString("action", "UNLOCK"),
            status = o.optString("status", "OK"),
            source = o.optString("source", "ANDROID")
        )
    }
}

data class AppSettings(
    val demoMode: Boolean = false,
    val warnBatteryPct: Int = 75,
    val eveningCutoff: String = "20:30",
    val quietStart: String = "22:30",
    val webAppBaseUrl: String = "https://YOUR_GITHUB_USERNAME.github.io/keepsake-lock/"
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("demoMode", demoMode)
        put("warnBatteryPct", warnBatteryPct)
        put("eveningCutoff", eveningCutoff)
        put("quietStart", quietStart)
        put("webAppBaseUrl", webAppBaseUrl)
    }

    companion object {
        fun fromJson(o: JSONObject): AppSettings = AppSettings(
            demoMode = o.optBoolean("demoMode", false),
            warnBatteryPct = o.optInt("warnBatteryPct", 75).coerceIn(10, 95),
            eveningCutoff = o.optString("eveningCutoff", "20:30"),
            quietStart = o.optString("quietStart", "22:30"),
            webAppBaseUrl = o.optString("webAppBaseUrl", "https://YOUR_GITHUB_USERNAME.github.io/keepsake-lock/")
        )
    }
}

data class TelemetryPayload(
    val id: Int,
    val unlocks: Int,
    val upMin: Long,
    val lastOpenMin: Long,
    val batteryMv: Int?,
    val batteryPct: Int?,
    val pulseMs: Int
) {
    companion object {
        fun parse(rawJson: String): TelemetryPayload? = try {
            val o = JSONObject(rawJson.trim())
            TelemetryPayload(
                id = o.optInt("id", 1),
                unlocks = o.optInt("u", 0),
                upMin = o.optLong("up", 0L),
                lastOpenMin = o.optLong("lo", -1L),
                batteryMv = if (o.has("mv") && o.optInt("mv") > 1000) o.optInt("mv") else null,
                batteryPct = if (o.has("pct")) o.optInt("pct").coerceIn(0, 100) else null,
                pulseMs = o.optInt("p", 250)
            )
        } catch (_: Exception) {
            null
        }
    }
}

object ShareConfigCodec {
    fun buildShareUrl(baseUrl: String, boxes: List<BoxProfile>, settings: AppSettings): String {
        val cleanBase = baseUrl.trim().substringBefore("#").substringBefore("?")
            .ifBlank { "https://YOUR_GITHUB_USERNAME.github.io/keepsake-lock/" }
        val arr = JSONArray()
        boxes.forEachIndexed { idx, b ->
            arr.put(JSONObject().apply {
                put("id", if (b.id > 0) b.id else idx + 1)
                put("name", b.name)
                put("ble", b.bleName)
                put("tok", b.token)
                put("col", b.colorHex)
            })
        }
        val root = JSONObject().apply {
            put("v", 21)
            put("warn", settings.warnBatteryPct)
            put("cutoff", settings.eveningCutoff)
            put("boxes", arr)
        }
        val encoded = Base64.encodeToString(
            root.toString().toByteArray(StandardCharsets.UTF_8),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
        return "$cleanBase#cfg=$encoded"
    }
}
