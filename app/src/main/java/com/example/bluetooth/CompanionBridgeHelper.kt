package com.example.bluetooth

import android.companion.AssociationInfo
import android.companion.AssociationRequest
import android.companion.BluetoothDeviceFilter
import android.companion.CompanionDeviceManager
import android.content.Context
import android.content.IntentSender
import android.os.Build
import androidx.core.content.ContextCompat
import com.example.data.EventSeverity
import com.example.data.PodVoiceRuntimeBus

/**
 * Uses Android's official CompanionDeviceManager API to associate the user's AirPods 4
 * with PodVoice. On Android 12–16 (including Samsung Galaxy S22 One UI), an active
 * CompanionDeviceManager association grants official Background Activity Launch (BAL)
 * exemption so AirPodsBridgeService can wake the screen and launch Google Assistant /
 * Gemini / Bixby immediately even when PodVoice is in the background or screen is off.
 */
object CompanionBridgeHelper {

    fun isSupported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O

    fun hasActiveAssociation(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return true
        val manager = context.getSystemService(CompanionDeviceManager::class.java) ?: return false
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                manager.myAssociations.isNotEmpty()
            } else {
                @Suppress("DEPRECATION")
                manager.associations.isNotEmpty()
            }
        } catch (_: Exception) {
            false
        }
    }

    fun requestAirPodsAssociation(
        context: Context,
        deviceAddress: String,
        onIntentSenderReady: (IntentSender) -> Unit,
        onAlreadyAssociated: () -> Unit,
        onFailure: (String) -> Unit,
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            onAlreadyAssociated()
            return
        }
        val manager = context.getSystemService(CompanionDeviceManager::class.java)
        if (manager == null) {
            onFailure("CompanionDeviceManager недоступен на этом устройстве")
            return
        }

        val filter = BluetoothDeviceFilter.Builder().apply {
            if (deviceAddress.isNotBlank()) {
                setAddress(deviceAddress)
            }
        }.build()

        val request = AssociationRequest.Builder()
            .addDeviceFilter(filter)
            .setSingleDevice(deviceAddress.isNotBlank())
            .build()

        PodVoiceRuntimeBus.log(
            "COMPANION",
            if (deviceAddress.isNotBlank()) {
                "Запрос системной привязки CompanionDeviceManager ($deviceAddress)…"
            } else {
                "Запрос системной привязки CompanionDeviceManager (выбор Bluetooth)…"
            },
            EventSeverity.INFO,
        )

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                manager.associate(
                    request,
                    ContextCompat.getMainExecutor(context),
                    object : CompanionDeviceManager.Callback() {
                        override fun onAssociationPending(intentSender: IntentSender) {
                            onIntentSenderReady(intentSender)
                        }

                        override fun onAssociationCreated(associationInfo: AssociationInfo) {
                            PodVoiceRuntimeBus.log(
                                "COMPANION",
                                "Привязка CompanionDeviceManager активна — фоновый запуск ассистента разрешён",
                                EventSeverity.SUCCESS,
                            )
                            onAlreadyAssociated()
                        }

                        override fun onFailure(error: CharSequence?) {
                            val msg = error?.toString() ?: "Не удалось привязать наушники"
                            PodVoiceRuntimeBus.log("COMPANION", "Ошибка привязки: $msg", EventSeverity.WARNING)
                            onFailure(msg)
                        }
                    },
                )
            } else {
                @Suppress("DEPRECATION")
                manager.associate(
                    request,
                    object : CompanionDeviceManager.Callback() {
                        @Deprecated("Deprecated in Java")
                        override fun onDeviceFound(chooserLauncher: IntentSender) {
                            onIntentSenderReady(chooserLauncher)
                        }

                        override fun onFailure(error: CharSequence?) {
                            val msg = error?.toString() ?: "Не удалось привязать наушники"
                            PodVoiceRuntimeBus.log("COMPANION", "Ошибка привязки: $msg", EventSeverity.WARNING)
                            onFailure(msg)
                        }
                    },
                    null,
                )
            }
        } catch (e: Exception) {
            val msg = e.localizedMessage ?: "Ошибка запуска CompanionDeviceManager"
            PodVoiceRuntimeBus.log("COMPANION", msg, EventSeverity.ERROR)
            onFailure(msg)
        }
    }
}
