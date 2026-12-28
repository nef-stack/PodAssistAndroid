package com.example.ui

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.net.Uri
import android.provider.Settings
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.assistant.AssistantLauncher
import com.example.assistant.DiscoveredAssistant
import com.example.bluetooth.AapApplyResult
import com.example.bluetooth.AirPodsAapController
import com.example.bluetooth.BluetoothDeviceInspector
import com.example.bluetooth.CompanionBridgeHelper
import com.example.bluetooth.PairedAudioDevice
import com.example.data.BridgeRuntimeState
import com.example.data.DiagnosticEvent
import com.example.data.PodVoiceRuntimeBus
import com.example.data.PodVoiceSettings
import com.example.data.SettingsRepository
import com.example.data.StemHoldAction
import com.example.data.TargetAssistantType
import com.example.service.AirPodsBridgeService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class PodVoiceTab {
    DASHBOARD,
    GESTURES,
    SETUP,
}

data class SystemEnvironmentState(
    val hasBluetoothConnect: Boolean = false,
    val hasBluetoothScan: Boolean = false,
    val hasNotificationPermission: Boolean = false,
    val hasCompanionAssociation: Boolean = false,
    val isBluetoothEnabled: Boolean = false,
    val pairedDevices: List<PairedAudioDevice> = emptyList(),
    val discoveredAssistants: List<DiscoveredAssistant> = emptyList(),
    val isApplyingAap: Boolean = false,
    val statusMessage: String? = null,
)

data class PodVoiceUiState(
    val settings: PodVoiceSettings = PodVoiceSettings(),
    val runtime: BridgeRuntimeState = BridgeRuntimeState(),
    val events: List<DiagnosticEvent> = emptyList(),
    val env: SystemEnvironmentState = SystemEnvironmentState(),
)

class PodVoiceViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val settingsRepo = SettingsRepository(appContext)
    private val envState = MutableStateFlow(SystemEnvironmentState())

    val uiState: StateFlow<PodVoiceUiState> = combine(
        settingsRepo.settingsFlow,
        PodVoiceRuntimeBus.runtimeState,
        PodVoiceRuntimeBus.events,
        envState,
    ) { settings, runtime, events, env ->
        PodVoiceUiState(
            settings = settings,
            runtime = runtime,
            events = events,
            env = env,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = PodVoiceUiState(),
    )

    init {
        refreshEnvironment()
    }

    fun refreshEnvironment() {
        val btConnect = BluetoothDeviceInspector.hasBluetoothConnectPermission(appContext)
        val btScan = BluetoothDeviceInspector.hasBluetoothScanPermission(appContext)
        val notif = BluetoothDeviceInspector.hasNotificationPermission(appContext)
        val companionOk = CompanionBridgeHelper.hasActiveAssociation(appContext)
        val btEnabled = BluetoothDeviceInspector.isBluetoothEnabled(appContext)
        val paired = if (btConnect) BluetoothDeviceInspector.getPairedAudioDevices(appContext) else emptyList()
        val assistants = AssistantLauncher.discoverInstalledAssistants(appContext)

        envState.update {
            it.copy(
                hasBluetoothConnect = btConnect,
                hasBluetoothScan = btScan,
                hasNotificationPermission = notif,
                hasCompanionAssociation = companionOk,
                isBluetoothEnabled = btEnabled,
                pairedDevices = paired,
                discoveredAssistants = assistants,
            )
        }

        val activeConnected = paired.firstOrNull { it.isConnected && it.isLikelyAirPods }
            ?: paired.firstOrNull { it.isConnected }
        val connectedBtDevice = activeConnected?.address?.let {
            BluetoothDeviceInspector.findBluetoothDevice(appContext, it)
        }
        val hfpBattery = BluetoothDeviceInspector.readHfpBatteryLevel(connectedBtDevice)
        PodVoiceRuntimeBus.updateState { state ->
            state.copy(
                bluetoothEnabled = btEnabled,
                connectedDeviceName = activeConnected?.name ?: state.connectedDeviceName,
                connectedDeviceAddress = activeConnected?.address ?: state.connectedDeviceAddress,
                hfpConnected = activeConnected?.isConnected ?: state.hfpConnected,
                overallBatteryPercent = hfpBattery ?: state.overallBatteryPercent,
            )
        }
    }

    fun toggleBridge(enable: Boolean) {
        viewModelScope.launch {
            if (enable) {
                if (!BluetoothDeviceInspector.hasBluetoothConnectPermission(appContext)) {
                    showMessage("Сначала выдайте разрешение Bluetooth для работы моста")
                    return@launch
                }
                val started = AirPodsBridgeService.start(appContext)
                settingsRepo.setBridgeEnabled(started)
                if (started) {
                    showMessage("Мост AirPods 4 запущен в фоне")
                } else {
                    showMessage("Не удалось запустить фоновый мост")
                }
            } else {
                AirPodsBridgeService.stop(appContext)
                settingsRepo.setBridgeEnabled(false)
                showMessage("Фоновый мост остановлен")
            }
            refreshEnvironment()
        }
    }

    fun selectDevice(address: String, name: String) {
        viewModelScope.launch {
            settingsRepo.setSelectedDevice(address, name)
            showMessage(
                if (address.isBlank()) "Включён автовыбор любых AirPods"
                else "Выбраны наушники: $name"
            )
            refreshEnvironment()
        }
    }

    fun selectAssistant(
        type: TargetAssistantType,
        customPackage: String = "",
        customLabel: String = "",
    ) {
        viewModelScope.launch {
            settingsRepo.setTargetAssistant(type, customPackage, customLabel)
        }
    }

    fun setScoMonitorEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setScoMonitorEnabled(enabled) }
    }

    fun setMediaButtonFallbackEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setMediaButtonFallbackEnabled(enabled) }
    }

    fun setTriplePressTriggerEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setTriplePressTriggerEnabled(enabled) }
    }

    fun setActivationChimeEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setActivationChimeEnabled(enabled) }
    }

    fun setHapticFeedbackEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setHapticFeedbackEnabled(enabled) }
    }

    fun setRouteBluetoothScoMic(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setRouteBluetoothScoMic(enabled) }
    }

    fun setWakeLockScreen(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setWakeLockScreen(enabled) }
    }

    fun setTriggerDelayMs(delayMs: Int) {
        viewModelScope.launch { settingsRepo.setTriggerDelayMs(delayMs) }
    }

    fun setStemActions(left: StemHoldAction, right: StemHoldAction) {
        viewModelScope.launch { settingsRepo.setStemActions(left, right) }
    }

    fun applyAapStemConfig() {
        val snapshot = uiState.value.settings
        if (envState.value.isApplyingAap) return
        viewModelScope.launch {
            envState.update { it.copy(isApplyingAap = true) }
            val result = AirPodsAapController.applyStemHoldMapping(
                context = appContext,
                deviceAddress = snapshot.selectedDeviceAddress,
                leftAction = snapshot.leftStemAction,
                rightAction = snapshot.rightStemAction,
            )
            envState.update { it.copy(isApplyingAap = false) }
            when (result) {
                is AapApplyResult.Success -> showMessage(result.message)
                is AapApplyResult.Failure -> showMessage(result.reason)
            }
        }
    }

    fun testAssistantTrigger(launchContext: Context = appContext) {
        val snapshot = uiState.value.settings
        viewModelScope.launch {
            val ok = AssistantLauncher.triggerAssistant(
                context = launchContext,
                settings = snapshot,
                source = "Тест из PodVoice",
                bypassDebounce = true,
            )
            if (!ok) {
                showMessage("На телефоне не найден установленный голосовой ассистент")
            }
        }
    }

    fun requestCompanionAssociation(onIntentSenderReady: (IntentSender) -> Unit) {
        val current = uiState.value
        val address = current.settings.selectedDeviceAddress
            .ifBlank { current.runtime.connectedDeviceAddress.orEmpty() }
            .ifBlank { current.env.pairedDevices.firstOrNull { it.isLikelyAirPods }?.address.orEmpty() }

        CompanionBridgeHelper.requestAirPodsAssociation(
            context = appContext,
            deviceAddress = address,
            onIntentSenderReady = onIntentSenderReady,
            onAlreadyAssociated = {
                refreshEnvironment()
                showMessage("Привязка AirPods активна — запуск ассистента из фона разрешён")
            },
            onFailure = { err ->
                showMessage(err)
            },
        )
    }

    fun clearLogs() {
        PodVoiceRuntimeBus.clearLogs()
    }

    fun formatLogs(): String = PodVoiceRuntimeBus.formatLogsForClipboard()

    fun consumeStatusMessage() {
        envState.update { it.copy(statusMessage = null) }
    }

    fun showMessage(msg: String) {
        envState.update { it.copy(statusMessage = msg) }
    }

    fun openBluetoothSettings() {
        launchSettingsIntent(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
    }

    fun openVoiceAssistantSettings() {
        val primary = Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)
        if (!launchSettingsIntent(primary)) {
            launchSettingsIntent(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
        }
    }

    fun openAppDetailsForBattery() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", appContext.packageName, null)
        }
        launchSettingsIntent(intent)
    }

    private fun launchSettingsIntent(intent: Intent): Boolean {
        return try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            appContext.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }
}
