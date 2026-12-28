package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.podVoiceDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "podvoice_settings"
)

enum class TargetAssistantType(val id: String) {
    SYSTEM_DEFAULT("system_default"),
    GOOGLE_GEMINI("google_gemini"),
    GEMINI_APP("gemini_app"),
    SAMSUNG_BIXBY("samsung_bixby"),
    CUSTOM_PACKAGE("custom_package");

    companion object {
        fun fromId(id: String?): TargetAssistantType =
            entries.firstOrNull { it.id == id } ?: GOOGLE_GEMINI
    }
}

enum class StemHoldAction(val aapValue: Byte) {
    VOICE_ASSISTANT(0x01),
    NOISE_CONTROL(0x02);

    companion object {
        fun fromName(value: String?): StemHoldAction =
            entries.firstOrNull { it.name == value } ?: VOICE_ASSISTANT
    }
}

data class PodVoiceSettings(
    val bridgeEnabled: Boolean = false,
    val selectedDeviceAddress: String = "",
    val selectedDeviceName: String = "",
    val targetAssistant: TargetAssistantType = TargetAssistantType.GOOGLE_GEMINI,
    val customAssistantPackage: String = "",
    val customAssistantLabel: String = "",
    val scoMonitorEnabled: Boolean = true,
    val mediaButtonFallbackEnabled: Boolean = true,
    val triplePressTriggerEnabled: Boolean = true,
    val activationChimeEnabled: Boolean = true,
    val hapticFeedbackEnabled: Boolean = true,
    val routeBluetoothScoMic: Boolean = false,
    val wakeLockScreen: Boolean = true,
    val triggerDelayMs: Int = 180,
    val leftStemAction: StemHoldAction = StemHoldAction.VOICE_ASSISTANT,
    val rightStemAction: StemHoldAction = StemHoldAction.VOICE_ASSISTANT,
)

class SettingsRepository(private val context: Context) {

    private object Keys {
        val BRIDGE_ENABLED = booleanPreferencesKey("bridge_enabled")
        val SELECTED_DEVICE_ADDRESS = stringPreferencesKey("selected_device_address")
        val SELECTED_DEVICE_NAME = stringPreferencesKey("selected_device_name")
        val TARGET_ASSISTANT = stringPreferencesKey("target_assistant")
        val CUSTOM_ASSISTANT_PACKAGE = stringPreferencesKey("custom_assistant_package")
        val CUSTOM_ASSISTANT_LABEL = stringPreferencesKey("custom_assistant_label")
        val SCO_MONITOR_ENABLED = booleanPreferencesKey("sco_monitor_enabled")
        val MEDIA_BUTTON_FALLBACK = booleanPreferencesKey("media_button_fallback")
        val TRIPLE_PRESS_TRIGGER = booleanPreferencesKey("triple_press_trigger")
        val ACTIVATION_CHIME = booleanPreferencesKey("activation_chime")
        val HAPTIC_FEEDBACK = booleanPreferencesKey("haptic_feedback")
        val ROUTE_BT_SCO = booleanPreferencesKey("force_bt_sco_v2")
        val WAKE_LOCK_SCREEN = booleanPreferencesKey("wake_lock_screen")
        val TRIGGER_DELAY_MS = intPreferencesKey("trigger_delay_ms")
        val LEFT_STEM_ACTION = stringPreferencesKey("left_stem_action")
        val RIGHT_STEM_ACTION = stringPreferencesKey("right_stem_action")
    }

    val settingsFlow: Flow<PodVoiceSettings> = context.podVoiceDataStore.data.map { prefs ->
        PodVoiceSettings(
            bridgeEnabled = prefs[Keys.BRIDGE_ENABLED] ?: false,
            selectedDeviceAddress = prefs[Keys.SELECTED_DEVICE_ADDRESS] ?: "",
            selectedDeviceName = prefs[Keys.SELECTED_DEVICE_NAME] ?: "",
            targetAssistant = TargetAssistantType.fromId(prefs[Keys.TARGET_ASSISTANT]),
            customAssistantPackage = prefs[Keys.CUSTOM_ASSISTANT_PACKAGE] ?: "",
            customAssistantLabel = prefs[Keys.CUSTOM_ASSISTANT_LABEL] ?: "",
            scoMonitorEnabled = prefs[Keys.SCO_MONITOR_ENABLED] ?: true,
            mediaButtonFallbackEnabled = prefs[Keys.MEDIA_BUTTON_FALLBACK] ?: true,
            triplePressTriggerEnabled = prefs[Keys.TRIPLE_PRESS_TRIGGER] ?: true,
            activationChimeEnabled = prefs[Keys.ACTIVATION_CHIME] ?: true,
            hapticFeedbackEnabled = prefs[Keys.HAPTIC_FEEDBACK] ?: true,
            routeBluetoothScoMic = prefs[Keys.ROUTE_BT_SCO] ?: false,
            wakeLockScreen = prefs[Keys.WAKE_LOCK_SCREEN] ?: true,
            triggerDelayMs = (prefs[Keys.TRIGGER_DELAY_MS] ?: 180).coerceIn(0, 800),
            leftStemAction = StemHoldAction.fromName(prefs[Keys.LEFT_STEM_ACTION]),
            rightStemAction = StemHoldAction.fromName(prefs[Keys.RIGHT_STEM_ACTION]),
        )
    }

    suspend fun setBridgeEnabled(enabled: Boolean) {
        context.podVoiceDataStore.edit { it[Keys.BRIDGE_ENABLED] = enabled }
    }

    suspend fun setSelectedDevice(address: String, name: String) {
        context.podVoiceDataStore.edit {
            it[Keys.SELECTED_DEVICE_ADDRESS] = address
            it[Keys.SELECTED_DEVICE_NAME] = name
        }
    }

    suspend fun setTargetAssistant(
        type: TargetAssistantType,
        customPackage: String = "",
        customLabel: String = "",
    ) {
        context.podVoiceDataStore.edit {
            it[Keys.TARGET_ASSISTANT] = type.id
            if (type == TargetAssistantType.CUSTOM_PACKAGE) {
                it[Keys.CUSTOM_ASSISTANT_PACKAGE] = customPackage
                it[Keys.CUSTOM_ASSISTANT_LABEL] = customLabel
            }
        }
    }

    suspend fun setScoMonitorEnabled(enabled: Boolean) {
        context.podVoiceDataStore.edit { it[Keys.SCO_MONITOR_ENABLED] = enabled }
    }

    suspend fun setMediaButtonFallbackEnabled(enabled: Boolean) {
        context.podVoiceDataStore.edit { it[Keys.MEDIA_BUTTON_FALLBACK] = enabled }
    }

    suspend fun setTriplePressTriggerEnabled(enabled: Boolean) {
        context.podVoiceDataStore.edit { it[Keys.TRIPLE_PRESS_TRIGGER] = enabled }
    }

    suspend fun setActivationChimeEnabled(enabled: Boolean) {
        context.podVoiceDataStore.edit { it[Keys.ACTIVATION_CHIME] = enabled }
    }

    suspend fun setHapticFeedbackEnabled(enabled: Boolean) {
        context.podVoiceDataStore.edit { it[Keys.HAPTIC_FEEDBACK] = enabled }
    }

    suspend fun setRouteBluetoothScoMic(enabled: Boolean) {
        context.podVoiceDataStore.edit { it[Keys.ROUTE_BT_SCO] = enabled }
    }

    suspend fun setWakeLockScreen(enabled: Boolean) {
        context.podVoiceDataStore.edit { it[Keys.WAKE_LOCK_SCREEN] = enabled }
    }

    suspend fun setTriggerDelayMs(delayMs: Int) {
        context.podVoiceDataStore.edit { it[Keys.TRIGGER_DELAY_MS] = delayMs.coerceIn(0, 800) }
    }

    suspend fun setStemActions(left: StemHoldAction, right: StemHoldAction) {
        context.podVoiceDataStore.edit {
            it[Keys.LEFT_STEM_ACTION] = left.name
            it[Keys.RIGHT_STEM_ACTION] = right.name
        }
    }
}
