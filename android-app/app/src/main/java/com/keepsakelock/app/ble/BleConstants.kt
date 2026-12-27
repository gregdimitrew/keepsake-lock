package com.keepsakelock.app.ble

import java.util.UUID

object BleConstants {
    // Exact v21 ESP32-C3 BLE GATT UUIDs (matches keepsake_lock_v21.ino)
    val SERVICE_UUID: UUID   = UUID.fromString("7e2a0001-9c4f-4b8d-a31e-6f5c2d1b0001")
    val CHAR_CMD_UUID: UUID  = UUID.fromString("7e2a0002-9c4f-4b8d-a31e-6f5c2d1b0001")
    val CHAR_STAT_UUID: UUID = UUID.fromString("7e2a0003-9c4f-4b8d-a31e-6f5c2d1b0001")
    val CHAR_TELE_UUID: UUID = UUID.fromString("7e2a0004-9c4f-4b8d-a31e-6f5c2d1b0001")
    val CCCD_UUID: UUID      = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
}
