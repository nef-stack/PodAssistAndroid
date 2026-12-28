package com.example

import android.app.KeyguardManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.example.assistant.AssistantLauncher
import com.example.data.SettingsRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Transparent lock-screen-capable activity registered for android.intent.action.VOICE_COMMAND
 * and android.intent.action.ASSIST. When the user long-presses the force sensor on Apple AirPods 4,
 * Android's Bluetooth HFP stack dispatches ACTION_VOICE_COMMAND here so PodVoice can play the
 * Siri-style chime, route the AirPods SCO mic, wake the screen, and launch the chosen assistant.
 */
class VoiceTriggerActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val settingsRepo = SettingsRepository(applicationContext)
        val actionName = intent?.action ?: "VOICE_TRIGGER"

        lifecycleScope.launch {
            val settings = settingsRepo.settingsFlow.first()

            if (settings.wakeLockScreen) {
                configureLockScreenWake()
            }

            val sourceLabel = when (actionName) {
                android.content.Intent.ACTION_VOICE_COMMAND -> "AirPods HFP (VOICE_COMMAND)"
                android.content.Intent.ACTION_ASSIST -> "Системный ASSIST"
                else -> "Прямой вызов ($actionName)"
            }

            AssistantLauncher.triggerAssistant(
                context = applicationContext,
                settings = settings,
                source = sourceLabel,
            )

            finish()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
            } else {
                @Suppress("DEPRECATION")
                overridePendingTransition(0, 0)
            }
        }
    }

    private fun configureLockScreenWake() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
        val km = getSystemService(KeyguardManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && km != null && km.isKeyguardLocked) {
            try {
                km.requestDismissKeyguard(this, null)
            } catch (_: Exception) {
                // Allowed to stay over lock screen if dismiss requires PIN
            }
        }
    }
}
