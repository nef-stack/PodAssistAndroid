package com.example.service

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.example.bluetooth.BluetoothDeviceInspector
import com.example.data.EventSeverity
import com.example.data.PodVoiceRuntimeBus
import com.example.data.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class BluetoothConnectionReceiver : BroadcastReceiver() {

    @SuppressLint("MissingPermission")
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val device: BluetoothDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }

        if (!BluetoothDeviceInspector.hasBluetoothConnectPermission(context)) return
        val deviceName = try {
            device?.name ?: device?.address ?: "Bluetooth"
        } catch (_: SecurityException) {
            "Bluetooth"
        }

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val settings = SettingsRepository(context.applicationContext).settingsFlow.first()
                val matches = device != null && (
                    (settings.selectedDeviceAddress.isNotBlank() &&
                        device.address.equals(settings.selectedDeviceAddress, ignoreCase = true)) ||
                        (settings.selectedDeviceAddress.isBlank() &&
                            BluetoothDeviceInspector.isLikelyAirPods(device))
                    )

                if (!matches) return@launch

                when (action) {
                    BluetoothDevice.ACTION_ACL_CONNECTED -> {
                        PodVoiceRuntimeBus.updateState {
                            it.copy(
                                connectedDeviceName = deviceName,
                                connectedDeviceAddress = device.address,
                                bluetoothEnabled = true,
                            )
                        }
                        PodVoiceRuntimeBus.log("ACL", "Подключены $deviceName", EventSeverity.SUCCESS)
                        if (settings.bridgeEnabled && !PodVoiceRuntimeBus.runtimeState.value.serviceRunning) {
                            AirPodsBridgeService.start(context.applicationContext)
                        }
                    }

                    BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                        PodVoiceRuntimeBus.updateState {
                            it.copy(
                                connectedDeviceName = null,
                                connectedDeviceAddress = null,
                                hfpConnected = false,
                                a2dpConnected = false,
                                scoAudioActive = false,
                            )
                        }
                        PodVoiceRuntimeBus.log("ACL", "Отключены $deviceName", EventSeverity.INFO)
                    }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}
