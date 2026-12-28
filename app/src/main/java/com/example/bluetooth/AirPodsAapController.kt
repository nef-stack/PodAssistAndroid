package com.example.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.os.Build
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
 * Communicates with connected Apple AirPods over the Apple Accessory Protocol (AAP).
 *
 * Genuine Apple AirPods (including AirPods 4) expose AAP over Bluetooth Classic BR/EDR L2CAP
 * on PSM 0x1001 (4097), rather than standard RFCOMM. On Android devices, BR/EDR L2CAP sockets
 * are hidden APIs and may be restricted by the OS on non-rooted builds (such as Samsung One UI).
 * This controller tries encrypted/insecure BR/EDR L2CAP PSM 0x1001 first, then public L2CAP
 * CoC (API 29+), and finally RFCOMM UUID 74ec2172-0bad-4d01-8f77-997b2be0722a, logging the exact
 * outcome so the user knows immediately whether their firmware/OS allows AAP writes.
 */
object AirPodsAapController {

    private const val AAP_L2CAP_PSM = 0x1001
    private val AAP_UUID: UUID = UUID.fromString(BluetoothDeviceInspector.AAP_UUID_STRING)

    // AAP standard handshake packet
    private val HANDSHAKE_PACKET = byteArrayOf(
        0x00, 0x00, 0x04, 0x00, 0x01, 0x00, 0x02, 0x00,
        0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
    )

    // Enable extended notifications / control feature set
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

        try {
            BluetoothDeviceInspector.getAdapter(context)?.cancelDiscovery()
        } catch (_: SecurityException) {
            // ignore
        }

        PodVoiceRuntimeBus.log(
            tag = "AAP",
            message = "Подключение к $deviceName (BR/EDR L2CAP PSM 0x1001)…",
            severity = EventSeverity.INFO,
        )

        val attemptErrors = mutableListOf<String>()
        val connectedSocket = openAapSocket(device, attemptErrors)

        if (connectedSocket == null) {
            val blockedByAndroid = attemptErrors.any {
                it.contains("NoSuchMethod", ignoreCase = true) ||
                    it.contains("hidden", ignoreCase = true) ||
                    it.contains("L2CAP", ignoreCase = true)
            }
            val userMessage = if (blockedByAndroid) {
                "Android на Samsung S22 блокирует прямой канал AirPods AAP (L2CAP 0x1001) без root. " +
                    "Если у вас AirPods 4 с ANC: один раз назначьте удержание на Siri на любом iPhone/Mac (сохранится в чипе H2), " +
                    "либо включите «Тройное нажатие → Ассистент» ниже."
            } else {
                "Не удалось открыть канал AAP на $deviceName. Убедитесь, что AirPods 4 надеты и активны."
            }
            PodVoiceRuntimeBus.log(
                tag = "AAP",
                message = "Канал AAP недоступен: ${attemptErrors.joinToString(" | ")}",
                severity = EventSeverity.WARNING,
            )
            return@withContext AapApplyResult.Failure(userMessage)
        }

        val (transportLabel, socket) = connectedSocket
        try {
            val out = socket.outputStream
            out.write(HANDSHAKE_PACKET)
            out.flush()
            delay(180)

            out.write(ENABLE_NOTIFICATIONS_PACKET)
            out.flush()
            delay(140)

            out.write(buildHoldActionPacket(isLeft = true, action = leftAction))
            out.flush()
            delay(120)

            out.write(buildHoldActionPacket(isLeft = false, action = rightAction))
            out.flush()
            delay(160)

            val summary = "Команды AAP отправлены ($transportLabel) на $deviceName " +
                "(Л: ${labelFor(leftAction)}, П: ${labelFor(rightAction)})"
            PodVoiceRuntimeBus.log("AAP", summary, EventSeverity.SUCCESS)
            AapApplyResult.Success(summary)
        } catch (e: IOException) {
            val err = "Сбой передачи AAP ($transportLabel): ${e.localizedMessage}"
            PodVoiceRuntimeBus.log("AAP", err, EventSeverity.WARNING)
            AapApplyResult.Failure(err)
        } finally {
            try {
                socket.close()
            } catch (_: IOException) {
                // ignore
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun openAapSocket(
        device: BluetoothDevice,
        errors: MutableList<String>,
    ): Pair<String, BluetoothSocket>? {
        val factories: List<Pair<String, () -> BluetoothSocket?>> = listOf(
            "BR/EDR L2CAP" to {
                val method = BluetoothDevice::class.java.getMethod("createL2capSocket", Int::class.javaPrimitiveType)
                method.invoke(device, AAP_L2CAP_PSM) as? BluetoothSocket
            },
            "BR/EDR L2CAP Insecure" to {
                val method = BluetoothDevice::class.java.getMethod("createInsecureL2capSocket", Int::class.javaPrimitiveType)
                method.invoke(device, AAP_L2CAP_PSM) as? BluetoothSocket
            },
            "L2CAP Channel" to {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    device.createL2capChannel(AAP_L2CAP_PSM)
                } else {
                    null
                }
            },
            "RFCOMM AAP" to {
                device.createRfcommSocketToServiceRecord(AAP_UUID)
            },
        )

        for ((label, createSocket) in factories) {
            var socket: BluetoothSocket? = null
            try {
                socket = createSocket()
                if (socket == null) {
                    errors.add("$label: недоступен")
                    continue
                }
                socket.connect()
                return label to socket
            } catch (e: Exception) {
                val root = e.cause ?: e
                errors.add("$label: ${root.javaClass.simpleName}(${root.message})")
                try {
                    socket?.close()
                } catch (_: Exception) {
                    // ignore
                }
            }
        }
        return null
    }

    private fun labelFor(action: StemHoldAction): String = when (action) {
        StemHoldAction.VOICE_ASSISTANT -> "Ассистент"
        StemHoldAction.NOISE_CONTROL -> "Шумоподавление"
    }
}
