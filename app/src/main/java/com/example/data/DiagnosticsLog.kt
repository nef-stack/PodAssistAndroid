package com.example.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class EventSeverity {
    INFO,
    TRIGGER,
    SUCCESS,
    WARNING,
    ERROR,
}

data class DiagnosticEvent(
    val id: Long,
    val timestamp: String,
    val tag: String,
    val message: String,
    val severity: EventSeverity = EventSeverity.INFO,
)

data class AirPodsBatteryTelemetry(
    val modelName: String,
    val leftPercent: Int?,
    val rightPercent: Int?,
    val casePercent: Int?,
    val leftCharging: Boolean = false,
    val rightCharging: Boolean = false,
    val caseCharging: Boolean = false,
    val leftInEar: Boolean = false,
    val rightInEar: Boolean = false,
    val updatedAtMs: Long = System.currentTimeMillis(),
)

data class BridgeRuntimeState(
    val serviceRunning: Boolean = false,
    val bluetoothEnabled: Boolean = false,
    val connectedDeviceName: String? = null,
    val connectedDeviceAddress: String? = null,
    val hfpConnected: Boolean = false,
    val a2dpConnected: Boolean = false,
    val scoAudioActive: Boolean = false,
    val lastTriggerSource: String? = null,
    val lastTriggerTimestampMs: Long = 0L,
    val batteryTelemetry: AirPodsBatteryTelemetry? = null,
    val overallBatteryPercent: Int? = null,
)

/**
 * Process-wide reactive bridge state & live diagnostic signal log shared between
 * AirPodsBridgeService, VoiceTriggerActivity, BroadcastReceivers, and UI ViewModels.
 */
object PodVoiceRuntimeBus {
    private const val MAX_EVENTS = 80
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    private var nextEventId = 1L

    private val _runtimeState = MutableStateFlow(BridgeRuntimeState())
    val runtimeState: StateFlow<BridgeRuntimeState> = _runtimeState.asStateFlow()

    private val _events = MutableStateFlow<List<DiagnosticEvent>>(emptyList())
    val events: StateFlow<List<DiagnosticEvent>> = _events.asStateFlow()

    fun updateState(transform: (BridgeRuntimeState) -> BridgeRuntimeState) {
        _runtimeState.update(transform)
    }

    @Synchronized
    fun log(tag: String, message: String, severity: EventSeverity = EventSeverity.INFO) {
        val entry = DiagnosticEvent(
            id = nextEventId++,
            timestamp = timeFormat.format(Date()),
            tag = tag,
            message = message,
            severity = severity,
        )
        _events.update { current ->
            (listOf(entry) + current).take(MAX_EVENTS)
        }
    }

    fun clearLogs() {
        _events.value = emptyList()
    }

    fun formatLogsForClipboard(): String =
        _events.value.joinToString(separator = "\n") { "[${it.timestamp}] [${it.tag}] ${it.message}" }
}
