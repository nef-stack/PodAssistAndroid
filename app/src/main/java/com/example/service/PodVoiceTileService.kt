package com.example.service

import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.example.bluetooth.BluetoothDeviceInspector
import com.example.data.PodVoiceRuntimeBus
import com.example.data.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class PodVoiceTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refreshTileState()
    }

    override fun onClick() {
        super.onClick()
        val running = PodVoiceRuntimeBus.runtimeState.value.serviceRunning
        val repo = SettingsRepository(applicationContext)

        if (running) {
            AirPodsBridgeService.stop(applicationContext)
            CoroutineScope(Dispatchers.IO).launch { repo.setBridgeEnabled(false) }
        } else if (BluetoothDeviceInspector.hasBluetoothConnectPermission(applicationContext)) {
            val started = AirPodsBridgeService.start(applicationContext)
            CoroutineScope(Dispatchers.IO).launch { repo.setBridgeEnabled(started) }
        }
        refreshTileState()
    }

    private fun refreshTileState() {
        val tile = qsTile ?: return
        val state = PodVoiceRuntimeBus.runtimeState.value
        val hasPerm = BluetoothDeviceInspector.hasBluetoothConnectPermission(applicationContext)

        tile.state = when {
            !hasPerm -> Tile.STATE_UNAVAILABLE
            state.serviceRunning -> Tile.STATE_ACTIVE
            else -> Tile.STATE_INACTIVE
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = when {
                !hasPerm -> "Нет доступа BT"
                state.serviceRunning && state.connectedDeviceName != null -> state.connectedDeviceName
                state.serviceRunning -> "Активен"
                else -> "Выкл"
            }
        }
        tile.updateTile()
    }
}
