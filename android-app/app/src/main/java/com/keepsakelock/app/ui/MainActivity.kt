package com.keepsakelock.app.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.keepsakelock.app.ble.BleLockManager
import com.keepsakelock.app.data.BoxRepository
import com.keepsakelock.app.databinding.ActivityMainBinding
import com.keepsakelock.app.databinding.DialogBoxEditorBinding
import com.keepsakelock.app.databinding.DialogSettingsBinding
import com.keepsakelock.app.databinding.DialogShareLinkBinding
import com.keepsakelock.app.model.AppSettings
import com.keepsakelock.app.model.BoxProfile
import com.keepsakelock.app.model.ShareConfigCodec
import com.keepsakelock.app.model.UnlockEvent
import com.keepsakelock.app.notifications.ReminderWorker

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var repo: BoxRepository
    private lateinit var ble: BleLockManager
    private lateinit var boxAdapter: BoxAdapter
    private lateinit var logAdapter: LogAdapter

    private var busyUid: String? = null
    private var busyText: String = ""
    private var pendingBleAction: Pair<BoxProfile, String>? = null

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val allBleGranted = requiredBlePermissions().all { grants[it] == true || hasPerm(it) }
        val pending = pendingBleAction
        pendingBleAction = null
        if (allBleGranted && pending != null) {
            runBleCommand(pending.first, pending.second)
        } else if (pending != null) {
            Toast.makeText(this, "Bluetooth permission is required to unlock boxes.", Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        repo = BoxRepository(this)
        ble = BleLockManager(this)

        boxAdapter = BoxAdapter(
            onUnlock = { triggerCommand(it, "UNLOCK") },
            onSync = { triggerCommand(it, "SYNC") },
            onResetBat = { triggerCommand(it, "RESET_BAT") },
            onEdit = { showBoxEditorDialog(it) },
            onMarkReturned = {
                repo.markRemotesReturned(it.uid)
                Toast.makeText(this, "${it.name} marked as remotes returned.", Toast.LENGTH_SHORT).show()
                refreshUi()
            }
        )
        logAdapter = LogAdapter()

        binding.rvBoxes.layoutManager = LinearLayoutManager(this)
        binding.rvBoxes.adapter = boxAdapter

        binding.rvLogs.layoutManager = LinearLayoutManager(this)
        binding.rvLogs.adapter = logAdapter

        binding.btnTabBoxes.setOnClickListener { switchTab(showBoxes = true) }
        binding.btnTabLog.setOnClickListener { switchTab(showBoxes = false) }
        binding.btnAddBox.setOnClickListener { showBoxEditorDialog(null) }
        binding.btnShareIphone.setOnClickListener { showShareIphoneDialog() }
        binding.btnSettings.setOnClickListener { showSettingsDialog() }

        requestNotifPermissionIfNeeded()
        refreshUi()
    }

    override fun onDestroy() {
        super.onDestroy()
        ble.cleanup()
    }

    private fun switchTab(showBoxes: Boolean) {
        binding.rvBoxes.visibility = if (showBoxes) View.VISIBLE else View.GONE
        binding.rvLogs.visibility = if (showBoxes) View.GONE else View.VISIBLE
        refreshUi()
    }

    private fun refreshUi() {
        val settings = repo.getSettings()
        binding.tvDemoBanner.visibility = if (settings.demoMode) View.VISIBLE else View.GONE
        boxAdapter.submit(repo.getBoxes(), settings.warnBatteryPct, busyUid, busyText)
        logAdapter.submit(repo.getLogs())
    }

    private fun requiredBlePermissions(): List<String> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    } else {
        listOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }

    private fun hasPerm(p: String): Boolean =
        ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    private fun requestNotifPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !hasPerm(Manifest.permission.POST_NOTIFICATIONS)
        ) {
            permissionLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
        }
    }

    private fun triggerCommand(box: BoxProfile, action: String) {
        if (busyUid != null) return
        val settings = repo.getSettings()
        if (!settings.demoMode) {
            val missing = requiredBlePermissions().filterNot { hasPerm(it) }
            if (missing.isNotEmpty()) {
                pendingBleAction = box to action
                permissionLauncher.launch(missing.toTypedArray())
                return
            }
        }
        runBleCommand(box, action)
    }

    private fun runBleCommand(box: BoxProfile, action: String) {
        val settings = repo.getSettings()
        busyUid = box.uid
        busyText = "Starting..."
        refreshUi()

        ble.sendCommand(
            box = box,
            action = action,
            demoMode = settings.demoMode,
            onProgress = { msg ->
                busyText = msg
                refreshUi()
            },
            onComplete = { res ->
                busyUid = null
                busyText = ""

                val boxes = repo.getBoxes()
                val idx = boxes.indexOfFirst { it.uid == box.uid }
                if (idx >= 0) {
                    var updated = boxes[idx]
                    val now = System.currentTimeMillis()
                    res.telemetry?.let { t ->
                        updated = updated.copy(
                            unlockCount = t.unlocks,
                            lastBatteryMv = t.batteryMv ?: updated.lastBatteryMv,
                            lastBatteryPct = t.batteryPct ?: updated.lastBatteryPct,
                            lastResetAt = now - (t.upMin * 60_000L),
                            lastUnlockAt = if (t.lastOpenMin >= 0) now - (t.lastOpenMin * 60_000L) else updated.lastUnlockAt,
                            lastSyncAt = now
                        )
                    }
                    if (action == "UNLOCK" && res.statusText == "OK") {
                        updated = updated.copy(lastUnlockAt = now, remotesOut = true)
                    } else if (action == "RESET_BAT" && res.statusText == "BAT_RESET_OK") {
                        updated = updated.copy(unlockCount = 0, lastResetAt = now, lastBatAlertAt = 0L)
                    }
                    boxes[idx] = updated
                    repo.saveBoxes(boxes)
                }

                repo.addLog(
                    UnlockEvent(
                        boxName = box.name,
                        action = action,
                        status = res.statusText,
                        source = if (settings.demoMode) "SIM" else "ANDROID"
                    )
                )

                val toastMsg = res.errorMessage ?: when (res.statusText) {
                    "OK" -> "${box.name} unlocked!"
                    "DENIED" -> "Access denied — check unlock token!"
                    "COOLDOWN" -> "Solenoid cooling down — wait 2 seconds."
                    "BAT_RESET_OK" -> "${box.name} charge reset to 100%."
                    "BOOST_TEST_10S" -> "MT3608 held ON for 10s — check 5.00V!"
                    else -> "${box.name}: ${res.statusText}"
                }
                Toast.makeText(this, toastMsg, Toast.LENGTH_LONG).show()

                // Evaluate battery <= 75% alert right away
                ReminderWorker.evaluateAndNotify(this)
                refreshUi()
            }
        )
    }

    private fun showBoxEditorDialog(existing: BoxProfile?) {
        val dBinding = DialogBoxEditorBinding.inflate(layoutInflater)
        val nextNum = repo.getBoxes().size + 1
        dBinding.etBoxName.setText(existing?.name ?: "Room $nextNum")
        dBinding.etBleName.setText(existing?.bleName ?: "KeepsakeLock-0$nextNum")
        dBinding.etToken.setText(existing?.token ?: "BOX$nextNum-${(1000..9999).random()}")
        dBinding.etColor.setText(existing?.colorHex ?: "#D4A85F")
        dBinding.btnBenchBoost.visibility = if (existing != null) View.VISIBLE else View.GONE

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(if (existing != null) "Edit Keepsake Box" else "Add Keepsake Box")
            .setView(dBinding.root)
            .setPositiveButton("Save") { _, _ ->
                val name = dBinding.etBoxName.text.toString().trim()
                val bleName = dBinding.etBleName.text.toString().trim()
                val token = dBinding.etToken.text.toString().trim()
                val col = dBinding.etColor.text.toString().trim().ifBlank { "#D4A85F" }
                if (name.isBlank() || bleName.isBlank() || token.isBlank()) {
                    Toast.makeText(this, "Fill in Name, BLE Name, and Token.", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val saved = existing?.copy(
                    name = name, bleName = bleName, token = token, colorHex = col
                ) ?: BoxProfile(
                    id = nextNum, name = name, bleName = bleName, token = token, colorHex = col
                )
                repo.upsertBox(saved)
                refreshUi()
            }
            .setNegativeButton("Cancel", null)
            .apply {
                if (existing != null) {
                    setNeutralButton("Delete") { _, _ ->
                        repo.deleteBox(existing.uid)
                        refreshUi()
                    }
                }
            }
            .create()

        dBinding.btnBenchBoost.setOnClickListener {
            dialog.dismiss()
            if (existing != null) triggerCommand(existing, "TEST_BOOST")
        }

        dialog.show()
    }

    private fun showShareIphoneDialog() {
        val dBinding = DialogShareLinkBinding.inflate(layoutInflater)
        val settings = repo.getSettings()
        val boxes = repo.getBoxes()

        fun updatePreview(baseUrl: String): String {
            val url = ShareConfigCodec.buildShareUrl(baseUrl, boxes, settings)
            dBinding.tvSharePreview.text = url
            val qrBitmap = QrCodeHelper.generate(url, 560)
            if (qrBitmap != null) {
                dBinding.ivShareQrCode.setImageBitmap(qrBitmap)
                dBinding.layoutQrContainer.visibility = View.VISIBLE
                dBinding.tvQrCaption.visibility = View.VISIBLE
            } else {
                dBinding.layoutQrContainer.visibility = View.GONE
                dBinding.tvQrCaption.visibility = View.GONE
            }
            return url
        }

        dBinding.etWebBaseUrl.setText(settings.webAppBaseUrl)
        updatePreview(settings.webAppBaseUrl)

        dBinding.etWebBaseUrl.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                updatePreview(s?.toString().orEmpty())
            }
        })

        MaterialAlertDialogBuilder(this)
            .setTitle("Share iPhone Web BLE Link")
            .setView(dBinding.root)
            .setPositiveButton("Share Link") { _, _ ->
                val base = dBinding.etWebBaseUrl.text.toString().trim()
                repo.saveSettings(settings.copy(webAppBaseUrl = base))
                val fullUrl = ShareConfigCodec.buildShareUrl(base, boxes, settings)
                val msg = "Keepsake Lock iPhone Setup (${boxes.size} boxes):\n\n" +
                    "1. Install free 'Bluefy - Web BLE Browser' from the App Store.\n" +
                    "2. Paste this link into Bluefy and bookmark it:\n$fullUrl"
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, "Keepsake Lock iPhone Link")
                    putExtra(Intent.EXTRA_TEXT, msg)
                }
                startActivity(Intent.createChooser(shareIntent, "Share iPhone Link"))
            }
            .setNeutralButton("Copy Link") { _, _ ->
                val base = dBinding.etWebBaseUrl.text.toString().trim()
                repo.saveSettings(settings.copy(webAppBaseUrl = base))
                val fullUrl = ShareConfigCodec.buildShareUrl(base, boxes, settings)
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("Keepsake Lock Link", fullUrl))
                Toast.makeText(this, "iPhone #cfg= link copied!", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showSettingsDialog() {
        val dBinding = DialogSettingsBinding.inflate(layoutInflater)
        val settings = repo.getSettings()
        dBinding.swDemoMode.isChecked = settings.demoMode
        dBinding.etWarnPct.setText(settings.warnBatteryPct.toString())
        dBinding.etCutoffTime.setText(settings.eveningCutoff)
        dBinding.etQuietStart.setText(settings.quietStart)

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("Settings & Alerts")
            .setView(dBinding.root)
            .setPositiveButton("Save") { _, _ ->
                val updated = AppSettings(
                    demoMode = dBinding.swDemoMode.isChecked,
                    warnBatteryPct = (dBinding.etWarnPct.text.toString().toIntOrNull() ?: 75).coerceIn(10, 95),
                    eveningCutoff = dBinding.etCutoffTime.text.toString().trim().ifBlank { "20:30" },
                    quietStart = dBinding.etQuietStart.text.toString().trim().ifBlank { "22:30" },
                    webAppBaseUrl = settings.webAppBaseUrl
                )
                repo.saveSettings(updated)
                refreshUi()
                Toast.makeText(this, "Settings saved.", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .create()

        dBinding.btnClearLogs.setOnClickListener {
            repo.clearLogs()
            dialog.dismiss()
            refreshUi()
            Toast.makeText(this, "Event log cleared.", Toast.LENGTH_SHORT).show()
        }

        dialog.show()
    }
}
