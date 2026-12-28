package com.example.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.content.Context
import com.example.data.EventSeverity
import com.example.data.PodVoiceRuntimeBus
import com.example.data.StemHoldAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.UUID

sealed class AapApplyResult {
    data class Success(val message: String) : AapApplyResult()
    data class Failure(val reason: String) : AapApplyResult()
}

/**
 * Communicates with connected Apple AirPods over the Bluetooth Classic Apple Accessory Protocol
 * (AAP) RFCOMM channel (UUID 74ec2172-0bad-4d01-8f77-997b2be0722a) to configure stem press-and-hold
 * behavior (Voice Assistant / Siri vs Noise Control) on Left and Right earbuds.
 */
object AirPodsAapController {

    private val AAP_UUID: UUID = UUID.fromString(BluetoothDeviceInspector.AAP_UUID_STRING)

    // AAP standard handshake packet
    private val HANDSHAKE_PACKET = byteArrayOf(
        0x00, 0x00, 0x04, 0x00, 0x01, 0x00, 0x02, 0x00,
        0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
    )

    // Request extended features / notifications enablement
    private val ENABLE_NOTIFICATIONS_PACKET = byteArrayOf(
        0x04, 0x00, 0x04, 0x00, 0x0F, 0x00, 0xFF.toByte(), 0xFF.toByte(),
        0xFF.toByte(), 0xFF.toByte(),
    )

    /**
     * AAP Control Command 0x09:
     * Setting ID 0x1A = Left stem press-and-hold, 0x1B = Right stem press-and-hold
     * Value 0x01 = Siri / Voice Assistant (HFP BVRA), 0x02 = Noise Control cycle
     */
    private fun buildHoldActionPacket(isLeft: Boolean, action: StemHoldAction): ByteArray {
        val settingId: Byte = if (isLeft) 0x1A else 0x1B
        return byteArrayOf(
            0x04, 0x00, 0x04, 0x00,
            0x09, 0x00,
            settingId,
            action.aapValue,
            0x00, 0x00, 0x00,
        )
    }

    @SuppressLint("MissingPermission")
    suspend fun applyStemHoldMapping(
        context: Context,
        deviceAddress: String,
        leftAction: StemHoldAction,
        rightAction: StemHoldAction,
    ): AapApplyResult = withContext(Dispatchers.IO) {
        if (!BluetoothDeviceInspector.hasBluetoothConnectPermission(context)) {
            return@withContext AapApplyResult.Failure("Нет разрешения Bluetooth (BLUETOOTH_CONNECT)")
        }

        val device: BluetoothDevice = BluetoothDeviceInspector.findBluetoothDevice(context, deviceAddress)
            ?: return@withContext AapApplyResult.Failure(
                "AirPods 4 не найдены среди сопряжённых устройств. Сначала подключите их в настройках Bluetooth."
            )

        val deviceName = try {
            device.name ?: device.address
        } catch (_: SecurityException) {
            device.address
        }

        PodVoiceRuntimeBus.log(
            tag = "AAP",
            message = "Подключение к $deviceName по каналу Apple Accessory Protocol…",
            severity = EventSeverity.INFO,
        )

        val socket = try {
            device.createInsecureRfcommSocketToServiceRecord(AAP_UUID)
        } catch (e: IOException) {
            PodVoiceRuntimeBus.log("AAP", "Ошибка создания RFCOMM сокета: ${e.message}", EventSeverity.ERROR)
            return@withContext AapApplyResult.Failure("Не удалось открыть канал AAP: ${e.localizedMessage}")
        } catch (e: SecurityException) {
            return@withContext AapApplyResult.Failure("Отказано в доступе Bluetooth")
        }

        try {
            socket.connect()
            val out = socket.outputStream
            out.write(HANDSHAKE_PACKET)
            out.flush()
            delay(150)

            out.write(ENABLE_NOTIFICATIONS_PACKET)
            out.flush()
            delay(120)

            out.write(buildHoldActionPacket(isLeft = true, action = leftAction))
            out.flush()
            delay(100)

            out.write(buildHoldActionPacket(isLeft = false, action = rightAction))
            out.flush()
            delay(150)

            val summary = "Команды AAP отправлены на $deviceName (Л: ${labelFor(leftAction)}, П: ${labelFor(rightAction)})"
            PodVoiceRuntimeBus.log("AAP", summary, EventSeverity.SUCCESS)
            AapApplyResult.Success(summary)
        } catch (e: IOException) {
            val err = "Не удалось подключиться к AAP ($deviceName). Убедитесь, что AirPods 4 надеты и подключены к телефону."
            PodVoiceRuntimeBus.log("AAP", "$err (${e.message})", EventSeverity.WARNING)
            AapApplyResult.Failure(err)
        } finally {
            try {
                socket.close()
            } catch (_: IOException) {
                // ignore close errors
            }
        }
    }

    private fun labelFor(action: StemHoldAction): String = when (action) {
        StemHoldAction.VOICE_ASSISTANT -> "Ассистент"
        StemHoldAction.NOISE_CONTROL -> "Шумоподавление"
    }
}
