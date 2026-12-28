package com.example

import android.app.KeyguardManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.example.assistant.AssistantLauncher
import com.example.data.SettingsRepository
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Transparent lock-screen-capable activity handling both system ACTION_VOICE_COMMAND /
 * ACTION_ASSIST and background handoffs from AirPodsBridgeService. Because this Activity
 * becomes the active foreground Activity (waking the screen when locked), launching Google
 * Assistant / Gemini / Bixby from here succeeds cleanly without Android BAL blocks.
 */
class VoiceTriggerActivity : ComponentActivity() {

    companion object {
        const val EXTRA_FROM_BRIDGE = "com.example.extra.FROM_BRIDGE"
        const val EXTRA_SOURCE = "com.example.extra.SOURCE"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val settingsRepo = SettingsRepository(applicationContext)
        val fromBridge = intent?.getBooleanExtra(EXTRA_FROM_BRIDGE, false) == true
        val bridgeSource = intent?.getStringExtra(EXTRA_SOURCE)
        val actionName = intent?.action ?: "VOICE_TRIGGER"

        lifecycleScope.launch {
            val settings = settingsRepo.settingsFlow.first()

            if (settings.wakeLockScreen) {
                configureLockScreenWake()
            }

            val sourceLabel = bridgeSource ?: when (actionName) {
                android.content.Intent.ACTION_VOICE_COMMAND -> "AirPods HFP (VOICE_COMMAND)"
                android.content.Intent.ACTION_ASSIST -> "Системный ASSIST"
                else -> "Прямой вызов ($actionName)"
            }

            AssistantLauncher.triggerAssistant(
                context = this@VoiceTriggerActivity,
                settings = settings,
                source = sourceLabel,
                bypassDebounce = fromBridge,
            )

            // Give Samsung One UI time to complete window focus transition to the Assistant overlay
            delay(350)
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
