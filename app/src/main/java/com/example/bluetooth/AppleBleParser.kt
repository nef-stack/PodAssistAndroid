package com.example.bluetooth

import com.example.data.AirPodsBatteryTelemetry
import java.util.Locale

/**
 * Decodes real Apple Continuity / Proximity Pairing BLE Manufacturer Specific Data
 * (Company ID 0x004C, message type 0x07) broadcast by AirPods models, including
 * Apple AirPods 4 and AirPods 4 with Active Noise Cancellation, as well as Apple
 * HFP +IPHONEACCEV battery reports.
 */
object AppleBleParser {
    const val APPLE_COMPANY_ID = 0x004C
    const val PROXIMITY_PAIRING_TYPE: Byte = 0x07
    private const val MIN_PROXIMITY_LENGTH = 10

    data class ParsedBleResult(
        val telemetry: AirPodsBatteryTelemetry,
        val modelIdHex: String,
    )

    fun parseManufacturerData(data: ByteArray?): ParsedBleResult? {
        if (data == null || data.size < MIN_PROXIMITY_LENGTH) return null
        if (data[0] != PROXIMITY_PAIRING_TYPE) return null

        val payloadLen = data[1].toInt() and 0xFF
        if (payloadLen < 0x10) return null

        val modelId = ((data[3].toInt() and 0xFF) shl 8) or (data[4].toInt() and 0xFF)
        val modelHex = String.format(Locale.US, "0x%04X", modelId)
        val modelName = resolveModelName(modelId) ?: "AirPods ($modelHex)"

        val statusByte = data[5].toInt() and 0xFF
        val flipped = (statusByte and 0x20) == 0

        val rawPodA = (data[6].toInt() and 0xF0) shr 4
        val rawPodB = data[6].toInt() and 0x0F
        val rawCase = data[7].toInt() and 0x0F
        val chargeByte = (data[7].toInt() and 0xF0) shr 4

        val rawLeft = if (flipped) rawPodA else rawPodB
        val rawRight = if (flipped) rawPodB else rawPodA

        val leftPercent = decodeBatteryNibble(rawLeft)
        val rightPercent = decodeBatteryNibble(rawRight)
        val casePercent = decodeBatteryNibble(rawCase)

        // Ignore malformed/non-AirPods frames that carry no valid battery nibbles at all
        if (leftPercent == null && rightPercent == null && casePercent == null) {
            return null
        }

        val leftCharging = if (flipped) (chargeByte and 0x01) != 0 else (chargeByte and 0x02) != 0
        val rightCharging = if (flipped) (chargeByte and 0x02) != 0 else (chargeByte and 0x01) != 0
        val caseCharging = (chargeByte and 0x04) != 0

        val leftInEar = if (flipped) (statusByte and 0x02) != 0 else (statusByte and 0x08) != 0
        val rightInEar = if (flipped) (statusByte and 0x08) != 0 else (statusByte and 0x02) != 0

        return ParsedBleResult(
            telemetry = AirPodsBatteryTelemetry(
                modelName = modelName,
                leftPercent = leftPercent,
                rightPercent = rightPercent,
                casePercent = casePercent,
                leftCharging = leftCharging,
                rightCharging = rightCharging,
                caseCharging = caseCharging,
                leftInEar = leftInEar,
                rightInEar = rightInEar,
                updatedAtMs = System.currentTimeMillis(),
            ),
            modelIdHex = modelHex,
        )
    }

    /**
     * Parses Apple HFP vendor-specific AT+IPHONEACCEV arguments:
     * Format: [count, key1, val1, key2, val2, ...]
     * Key 1 = Battery level (0..9 -> 10%..100%).
     */
    fun parseIphoneAccevBattery(args: Array<out Any?>?): Int? {
        if (args == null || args.size < 3) return null
        val nums = args.mapNotNull {
            when (it) {
                is Int -> it
                is Number -> it.toInt()
                is String -> it.trim().toIntOrNull()
                else -> null
            }
        }
        if (nums.size < 3) return null
        var i = 1
        while (i + 1 < nums.size) {
            val key = nums[i]
            val value = nums[i + 1]
            if (key == 1 && value in 0..9) {
                return ((value + 1) * 10).coerceIn(0, 100)
            }
            i += 2
        }
        return null
    }

    private fun decodeBatteryNibble(nibble: Int): Int? = when {
        nibble == 10 -> 100
        nibble in 0..9 -> (nibble * 10 + 5).coerceIn(5, 95)
        else -> null // 0x0F indicates disconnected / unavailable
    }

    private fun resolveModelName(modelId: Int): String? = when (modelId) {
        0x1920, 0x2019 -> "AirPods 4"
        0x1B20, 0x201B, 0x1D20, 0x201D -> "AirPods 4 (ANC)"
        0x1420, 0x2014 -> "AirPods Pro 2"
        0x2420, 0x2024 -> "AirPods Pro 2 (USB-C)"
        0x1320, 0x2013 -> "AirPods 3"
        0x0E20, 0x200E -> "AirPods Pro"
        0x0F20, 0x200F -> "AirPods 2"
        0x0220, 0x2002 -> "AirPods 1"
        0x0A20, 0x200A, 0x1F20, 0x201F -> "AirPods Max"
        else -> null
    }
}
