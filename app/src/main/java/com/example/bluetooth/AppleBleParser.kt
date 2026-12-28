package com.example.bluetooth

import com.example.data.AirPodsBatteryTelemetry

/**
 * Decodes real Apple Continuity / Proximity Pairing BLE Manufacturer Specific Data
 * (Company ID 0x004C, message type 0x07, length >= 0x19) broadcast by AirPods models,
 * including Apple AirPods 4 and AirPods 4 with Active Noise Cancellation.
 */
object AppleBleParser {
    const val APPLE_COMPANY_ID = 0x004C
    private const val PROXIMITY_PAIRING_TYPE: Byte = 0x07
    private const val MIN_PROXIMITY_LENGTH = 27

    fun parseManufacturerData(data: ByteArray?): AirPodsBatteryTelemetry? {
        if (data == null || data.size < MIN_PROXIMITY_LENGTH) return null
        if (data[0] != PROXIMITY_PAIRING_TYPE) return null
        val payloadLen = data[1].toInt() and 0xFF
        if (payloadLen < 0x19) return null

        val modelId = ((data[3].toInt() and 0xFF) shl 8) or (data[4].toInt() and 0xFF)
        val modelName = resolveModelName(modelId) ?: return null

        val statusByte = data[5].toInt() and 0xFF
        val flipped = (statusByte and 0x20) == 0

        val rawPodA = (data[6].toInt() and 0xF0) shr 4
        val rawPodB = data[6].toInt() and 0x0F
        val rawCase = data[7].toInt() and 0x0F
        val chargeByte = (data[7].toInt() and 0xF0) shr 4

        val rawLeft = if (flipped) rawPodA else rawPodB
        val rawRight = if (flipped) rawPodB else rawPodA

        val leftCharging = if (flipped) (chargeByte and 0x01) != 0 else (chargeByte and 0x02) != 0
        val rightCharging = if (flipped) (chargeByte and 0x02) != 0 else (chargeByte and 0x01) != 0
        val caseCharging = (chargeByte and 0x04) != 0

        val leftInEar = if (flipped) (statusByte and 0x02) != 0 else (statusByte and 0x08) != 0
        val rightInEar = if (flipped) (statusByte and 0x08) != 0 else (statusByte and 0x02) != 0

        return AirPodsBatteryTelemetry(
            modelName = modelName,
            leftPercent = decodeBatteryNibble(rawLeft),
            rightPercent = decodeBatteryNibble(rawRight),
            casePercent = decodeBatteryNibble(rawCase),
            leftCharging = leftCharging,
            rightCharging = rightCharging,
            caseCharging = caseCharging,
            leftInEar = leftInEar,
            rightInEar = rightInEar,
            updatedAtMs = System.currentTimeMillis(),
        )
    }

    private fun decodeBatteryNibble(nibble: Int): Int? = when {
        nibble in 0..10 -> (nibble * 10).coerceIn(0, 100)
        else -> null // 0x0F indicates disconnected / unavailable
    }

    private fun resolveModelName(modelId: Int): String? = when (modelId) {
        0x1920 -> "AirPods 4"
        0x1B20 -> "AirPods 4 (ANC)"
        0x1420 -> "AirPods Pro 2"
        0x2420 -> "AirPods Pro 2 (USB-C)"
        0x1320 -> "AirPods 3"
        0x0E20 -> "AirPods Pro"
        0x0F20 -> "AirPods 2"
        0x0220 -> "AirPods 1"
        0x0A20 -> "AirPods Max"
        else -> null
    }
}
