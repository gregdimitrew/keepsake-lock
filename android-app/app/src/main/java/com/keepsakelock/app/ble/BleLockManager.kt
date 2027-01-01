package com.keepsakelock.app.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import com.keepsakelock.app.model.BoxProfile
import com.keepsakelock.app.model.TelemetryPayload
import java.nio.charset.StandardCharsets

data class BleCommandResult(
    val success: Boolean,
    val statusText: String,
    val telemetry: TelemetryPayload? = null,
    val errorMessage: String? = null
)

class BleLockManager(private val context: Context) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var activeGatt: BluetoothGatt? = null
    private var activeScanCallback: ScanCallback? = null
    private var finished = false

    fun isBluetoothReady(): Boolean {
        val mgr = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = mgr?.adapter
        return adapter != null && adapter.isEnabled
    }

    @SuppressLint("MissingPermission")
    fun sendCommand(
        box: BoxProfile,
        action: String,
        demoMode: Boolean,
        onProgress: (String) -> Unit,
        onComplete: (BleCommandResult) -> Unit
    ) {
        if (demoMode) {
            runSimulated(box, action, onProgress, onComplete)
            return
        }

        val mgr = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter: BluetoothAdapter? = mgr?.adapter
        val scanner = adapter?.bluetoothLeScanner
        if (adapter == null || !adapter.isEnabled || scanner == null) {
            onComplete(BleCommandResult(false, "BT_OFF", errorMessage = "Turn on Bluetooth first."))
            return
        }

        cleanup()
        finished = false
        onProgress("Scanning for ${box.bleName}...")

        val timeoutRunnable = Runnable {
            finishWith(
                BleCommandResult(
                    false, "TIMEOUT",
                    errorMessage = "${box.bleName} not found. Touch the box medallion to wake it from deep sleep."
                ),
                onComplete
            )
        }
        mainHandler.postDelayed(timeoutRunnable, 12_000L)

        val scanCallback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val dev = result.device ?: return
                val foundName = dev.name ?: result.scanRecord?.deviceName ?: ""
                if (foundName.equals(box.bleName, ignoreCase = true)) {
                    mainHandler.post {
                        if (finished) return@post
                        stopScanOnly(scanner)
                        mainHandler.removeCallbacks(timeoutRunnable)
                        onProgress("Connecting to ${box.bleName}...")
                        connectAndRun(dev, box, action, onProgress, onComplete)
                    }
                }
            }

            override fun onScanFailed(errorCode: Int) {
                mainHandler.post {
                    mainHandler.removeCallbacks(timeoutRunnable)
                    finishWith(
                        BleCommandResult(false, "SCAN_ERR_$errorCode", errorMessage = "BLE scan failed (code $errorCode)."),
                        onComplete
                    )
                }
            }
        }
        activeScanCallback = scanCallback

        val filters = listOf(
            ScanFilter.Builder().setDeviceName(box.bleName).build(),
            ScanFilter.Builder().setServiceUuid(ParcelUuid(BleConstants.SERVICE_UUID)).build()
        )
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        try {
            scanner.startScan(filters, settings, scanCallback)
        } catch (e: Exception) {
            mainHandler.removeCallbacks(timeoutRunnable)
            finishWith(BleCommandResult(false, "SCAN_EXC", errorMessage = e.message), onComplete)
        }
    }

    @SuppressLint("MissingPermission")
    private fun connectAndRun(
        device: BluetoothDevice,
        box: BoxProfile,
        action: String,
        onProgress: (String) -> Unit,
        onComplete: (BleCommandResult) -> Unit
    ) {
        var latestStatus = ""
        var latestTelemetry: TelemetryPayload? = null
        var cmdChar: BluetoothGattCharacteristic? = null
        var statChar: BluetoothGattCharacteristic? = null
        var teleChar: BluetoothGattCharacteristic? = null
        var servicesRequested = false
        var cccdStage = 0 // 0 = stat CCCD, 1 = tele CCCD, 2 = send command
        var commandSent = false
        var awaitingTeleRead = false

        fun reportProgress(msg: String) {
            if (!finished) onProgress(msg)
        }

        val gattTimeout = Runnable {
            if (!finished) {
                if (latestStatus.isNotEmpty()) {
                    finishWith(BleCommandResult(latestStatus != "DENIED", latestStatus, latestTelemetry), onComplete)
                } else {
                    finishWith(
                        BleCommandResult(false, "GATT_TIMEOUT", latestTelemetry, "Timed out waiting for box response."),
                        onComplete
                    )
                }
            }
        }
        mainHandler.postDelayed(gattTimeout, 12_000L)

        var cccdWatchdog: Runnable? = null

        fun sendCommandNow(gatt: BluetoothGatt) {
            if (finished || commandSent) return
            commandSent = true
            cccdWatchdog?.let { mainHandler.removeCallbacks(it) }
            val cc = cmdChar ?: return

            val msg = when (action) {
                "UNLOCK" -> "Unlocking latch..."
                "TEST_BOOST" -> "Holding 5.00V boost (10s)..."
                "RESET_BAT" -> "Resetting charge..."
                else -> "Syncing telemetry..."
            }
            reportProgress(msg)

            val payload = "$action:${box.token}".toByteArray(StandardCharsets.UTF_8)
            val wrote = writeCharCompat(gatt, cc, payload)
            if (!wrote) {
                mainHandler.removeCallbacks(gattTimeout)
                finishWith(
                    BleCommandResult(false, "WRITE_FAIL", latestTelemetry, "Failed to write BLE command."),
                    onComplete
                )
                return
            }

            // Fallback poll: if notifications aren't enabled or missed, read Status then Telemetry
            val pollDelay = if (action == "UNLOCK") 1100L else 850L
            mainHandler.postDelayed({
                if (!finished && latestStatus.isEmpty()) {
                    statChar?.let { gatt.readCharacteristic(it) }
                }
            }, pollDelay)
        }

        fun advanceSetup(gatt: BluetoothGatt) {
            if (finished || commandSent) return
            cccdWatchdog?.let { mainHandler.removeCallbacks(it) }

            while (cccdStage < 2) {
                val target = if (cccdStage == 0) statChar else teleChar
                cccdStage++
                if (target != null && enableNotify(gatt, target)) {
                    val wd = Runnable { advanceSetup(gatt) }
                    cccdWatchdog = wd
                    mainHandler.postDelayed(wd, 1200L)
                    return
                }
            }
            sendCommandNow(gatt)
        }

        fun completeWithStatus(gatt: BluetoothGatt) {
            if (finished) return
            if (latestTelemetry != null || teleChar == null) {
                mainHandler.removeCallbacks(gattTimeout)
                val ok = latestStatus != "DENIED"
                finishWith(BleCommandResult(ok, latestStatus, latestTelemetry), onComplete)
            } else if (!awaitingTeleRead) {
                awaitingTeleRead = true
                gatt.readCharacteristic(teleChar!!)
                mainHandler.postDelayed({
                    if (!finished) {
                        mainHandler.removeCallbacks(gattTimeout)
                        val ok = latestStatus != "DENIED"
                        finishWith(BleCommandResult(ok, latestStatus, latestTelemetry), onComplete)
                    }
                }, 800L)
            }
        }

        fun handleIncomingOnMain(gatt: BluetoothGatt, uuidStr: String, bytes: ByteArray, fromRead: Boolean) {
            if (finished) return
            val text = String(bytes, StandardCharsets.UTF_8).trim()
            if (uuidStr.equals(BleConstants.CHAR_TELE_UUID.toString(), ignoreCase = true)) {
                TelemetryPayload.parse(text)?.let { latestTelemetry = it }
                if (fromRead && latestStatus.isNotEmpty()) {
                    completeWithStatus(gatt)
                }
            } else if (uuidStr.equals(BleConstants.CHAR_STAT_UUID.toString(), ignoreCase = true)) {
                if (text.isNotEmpty() && text != "READY") {
                    latestStatus = text
                    mainHandler.postDelayed({ completeWithStatus(gatt) }, 280L)
                }
            }
        }

        // All BluetoothGattCallback methods dispatch onto mainHandler so UI updates never run on Binder threads!
        val callback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                mainHandler.post {
                    if (finished) return@post
                    if (newState == BluetoothProfile.STATE_CONNECTED) {
                        reportProgress("Negotiating BLE link...")
                        // Brief delay avoids Bluedroid collision with ESP32 onConnect telemetry notify
                        mainHandler.postDelayed({
                            if (!finished && !servicesRequested) {
                                val mtuQueued = gatt.requestMtu(247)
                                if (!mtuQueued) {
                                    servicesRequested = true
                                    reportProgress("Discovering lock service...")
                                    gatt.discoverServices()
                                } else {
                                    // Fallback if OEM doesn't fire onMtuChanged
                                    mainHandler.postDelayed({
                                        if (!finished && !servicesRequested) {
                                            servicesRequested = true
                                            reportProgress("Discovering lock service...")
                                            gatt.discoverServices()
                                        }
                                    }, 1200L)
                                }
                            }
                        }, 250L)
                    } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                        mainHandler.removeCallbacks(gattTimeout)
                        if (latestStatus.isNotEmpty()) {
                            finishWith(BleCommandResult(latestStatus != "DENIED", latestStatus, latestTelemetry), onComplete)
                        } else {
                            finishWith(
                                BleCommandResult(false, "DISCONNECTED", latestTelemetry, "Box disconnected early (status $status)."),
                                onComplete
                            )
                        }
                    }
                }
            }

            override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
                mainHandler.post {
                    if (!finished && !servicesRequested) {
                        servicesRequested = true
                        reportProgress("Discovering lock service...")
                        gatt.discoverServices()
                    }
                }
            }

            override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                mainHandler.post {
                    if (finished) return@post
                    if (status != BluetoothGatt.GATT_SUCCESS) {
                        mainHandler.removeCallbacks(gattTimeout)
                        finishWith(BleCommandResult(false, "SVC_ERR", errorMessage = "GATT service error ($status)."), onComplete)
                        return@post
                    }
                    val svc = gatt.getService(BleConstants.SERVICE_UUID)
                    if (svc == null) {
                        mainHandler.removeCallbacks(gattTimeout)
                        finishWith(BleCommandResult(false, "NO_SVC", errorMessage = "KeepsakeLock service not found."), onComplete)
                        return@post
                    }
                    cmdChar = svc.getCharacteristic(BleConstants.CHAR_CMD_UUID)
                    statChar = svc.getCharacteristic(BleConstants.CHAR_STAT_UUID)
                    teleChar = svc.getCharacteristic(BleConstants.CHAR_TELE_UUID)

                    if (cmdChar == null || statChar == null) {
                        mainHandler.removeCallbacks(gattTimeout)
                        finishWith(BleCommandResult(false, "NO_CHAR", errorMessage = "Missing GATT characteristics."), onComplete)
                        return@post
                    }
                    cccdStage = 0
                    advanceSetup(gatt)
                }
            }

            override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
                mainHandler.post { advanceSetup(gatt) }
            }

            override fun onCharacteristicChanged(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray
            ) {
                val uuidStr = characteristic.uuid.toString()
                val copy = value.copyOf()
                mainHandler.post { handleIncomingOnMain(gatt, uuidStr, copy, fromRead = false) }
            }

            @Deprecated("Deprecated in API 33")
            @Suppress("DEPRECATION")
            override fun onCharacteristicChanged(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic
            ) {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                    val uuidStr = characteristic.uuid.toString()
                    val copy = characteristic.value?.copyOf() ?: ByteArray(0)
                    mainHandler.post { handleIncomingOnMain(gatt, uuidStr, copy, fromRead = false) }
                }
            }

            override fun onCharacteristicRead(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray,
                status: Int
            ) {
                val uuidStr = characteristic.uuid.toString()
                val copy = value.copyOf()
                mainHandler.post { handleIncomingOnMain(gatt, uuidStr, copy, fromRead = true) }
            }

            @Deprecated("Deprecated in API 33")
            @Suppress("DEPRECATION")
            override fun onCharacteristicRead(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                status: Int
            ) {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                    val uuidStr = characteristic.uuid.toString()
                    val copy = characteristic.value?.copyOf() ?: ByteArray(0)
                    mainHandler.post { handleIncomingOnMain(gatt, uuidStr, copy, fromRead = true) }
                }
            }
        }

        activeGatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private fun enableNotify(gatt: BluetoothGatt, ch: BluetoothGattCharacteristic): Boolean {
        gatt.setCharacteristicNotification(ch, true)
        val desc = ch.getDescriptor(BleConstants.CCCD_UUID) ?: return false
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                gatt.writeDescriptor(desc, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) ==
                    BluetoothStatusCodes.SUCCESS
            } else {
                desc.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                gatt.writeDescriptor(desc)
            }
        } catch (_: Exception) {
            false
        }
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private fun writeCharCompat(gatt: BluetoothGatt, ch: BluetoothGattCharacteristic, bytes: ByteArray): Boolean {
        val preferredType = if ((ch.properties and BluetoothGattCharacteristic.PROPERTY_WRITE) != 0) {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        }
        val fallbackType = if (preferredType == BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        }

        fun tryWrite(wType: Int): Boolean = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                gatt.writeCharacteristic(ch, bytes, wType) == BluetoothStatusCodes.SUCCESS
            } else {
                ch.writeType = wType
                ch.value = bytes
                gatt.writeCharacteristic(ch)
            }
        } catch (_: Exception) {
            false
        }

        return tryWrite(preferredType) || tryWrite(fallbackType)
    }

    @SuppressLint("MissingPermission")
    private fun stopScanOnly(scanner: android.bluetooth.le.BluetoothLeScanner) {
        activeScanCallback?.let {
            try { scanner.stopScan(it) } catch (_: Exception) {}
        }
        activeScanCallback = null
    }

    @SuppressLint("MissingPermission")
    fun cleanup() {
        mainHandler.removeCallbacksAndMessages(null)
        val mgr = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        mgr?.adapter?.bluetoothLeScanner?.let { stopScanOnly(it) }
        activeGatt?.let {
            try { it.disconnect() } catch (_: Exception) {}
            try { it.close() } catch (_: Exception) {}
        }
        activeGatt = null
    }

    private fun finishWith(result: BleCommandResult, onComplete: (BleCommandResult) -> Unit) {
        if (finished) return
        finished = true
        cleanup()
        mainHandler.post { onComplete(result) }
    }

    private fun runSimulated(
        box: BoxProfile,
        action: String,
        onProgress: (String) -> Unit,
        onComplete: (BleCommandResult) -> Unit
    ) {
        onProgress(
            when (action) {
                "UNLOCK" -> "Simulating 250 ms pulse..."
                "TEST_BOOST" -> "Simulating 10s 5.00V boost..."
                else -> "Simulating telemetry sync..."
            }
        )
        mainHandler.postDelayed({
            val curPct = box.lastBatteryPct ?: 80
            val result = when (action) {
                "UNLOCK" -> {
                    val nextPct = (curPct - 4).coerceAtLeast(5)
                    val mv = 3300 + (nextPct * 880 / 100)
                    BleCommandResult(
                        true, "OK",
                        TelemetryPayload(box.id, box.unlockCount + 1, 120, 0, mv, nextPct, 250)
                    )
                }
                "RESET_BAT" -> BleCommandResult(
                    true, "BAT_RESET_OK",
                    TelemetryPayload(box.id, 0, 0, -1, 4190, 100, 250)
                )
                "TEST_BOOST" -> BleCommandResult(true, "BOOST_TEST_10S", null)
                else -> {
                    val mv = 3300 + (curPct * 880 / 100)
                    BleCommandResult(
                        true, "SYNC_OK",
                        TelemetryPayload(box.id, box.unlockCount, 90, 15, mv, curPct, 250)
                    )
                }
            }
            onComplete(result)
        }, 650L)
    }
}
