package com.example

import android.app.KeyguardManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.example.assistant.AssistantLauncher
import com.example.data.PodVoiceSettings
import com.example.data.SettingsRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Transparent lock-screen-capable activity handling background handoffs from AirPodsBridgeService.
 * Waits until this Activity receives real window focus (onWindowFocusChanged(true)) before
 * invoking Activity.showAssist(null), which requires the calling Activity to be the focused
 * top Activity in ActivityTaskManagerService so Android summons the Power-button Gemini overlay.
 */
class VoiceTriggerActivity : ComponentActivity() {

    companion object {
        const val EXTRA_FROM_BRIDGE = "com.example.extra.FROM_BRIDGE"
        const val EXTRA_SOURCE = "com.example.extra.SOURCE"
    }

    private lateinit var settingsDeferred: CompletableDeferred<PodVoiceSettings>
    private var hasTriggered = false
    private var overlayFocused = false
    private var isFinishingSelf = false
    private var fallbackTriggerJob: Job? = null
    private var finishJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prepareForTrigger(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        hasTriggered = false
        overlayFocused = false
        finishJob?.cancel()
        fallbackTriggerJob?.cancel()
        prepareForTrigger(intent)
        if (hasWindowFocus()) {
            fireAssistantTrigger()
        }
    }

    private fun prepareForTrigger(triggerIntent: Intent?) {
        val settingsRepo = SettingsRepository(applicationContext)
        settingsDeferred = CompletableDeferred()
        lifecycleScope.launch {
            val settings = settingsRepo.settingsFlow.first()
            if (settings.wakeLockScreen) {
                configureLockScreenWake()
            }
            settingsDeferred.complete(settings)
        }
        // Safety fallback in case lock screen delays onWindowFocusChanged(true)
        fallbackTriggerJob?.cancel()
        fallbackTriggerJob = lifecycleScope.launch {
            delay(380)
            if (!hasTriggered && !isFinishingSelf) {
                fireAssistantTrigger()
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            if (!hasTriggered) {
                fireAssistantTrigger()
            } else if (overlayFocused) {
                // User dismissed the Gemini overlay and focus returned to our transparent host
                finishSilently()
            }
        } else if (hasTriggered) {
            // Focus moved away (Gemini floating VoiceInteractionSession overlay is now active!)
            overlayFocused = true
            scheduleFinish(delayMs = 450L)
        }
    }

    override fun onPause() {
        super.onPause()
        if (hasTriggered && !isFinishingSelf) {
            scheduleFinish(delayMs = 300L)
        }
    }

    private fun fireAssistantTrigger() {
        if (hasTriggered || isFinishingSelf) return
        hasTriggered = true
        fallbackTriggerJob?.cancel()

        val fromBridge = intent?.getBooleanExtra(EXTRA_FROM_BRIDGE, false) == true
        val bridgeSource = intent?.getStringExtra(EXTRA_SOURCE)
        val actionName = intent?.action ?: "VOICE_TRIGGER"

        lifecycleScope.launch {
            val settings = settingsDeferred.await()

            val sourceLabel = bridgeSource ?: when (actionName) {
                Intent.ACTION_VOICE_COMMAND -> "AirPods HFP (VOICE_COMMAND)"
                Intent.ACTION_ASSIST -> "Системный ASSIST"
                else -> "Прямой вызов ($actionName)"
            }

            val outcome = AssistantLauncher.triggerAssistantWithOutcome(
                context = this@VoiceTriggerActivity,
                settings = settings,
                source = sourceLabel,
                bypassDebounce = fromBridge,
            )

            // Keep this transparent host alive long enough for VoiceInteractionManagerService
            // to collect assist context and display the Gemini overlay before finishing.
            val safetyDelayMs = if (outcome.usedSystemAssistOverlay) 2200L else 400L
            scheduleFinish(delayMs = safetyDelayMs)
        }
    }

    private fun scheduleFinish(delayMs: Long) {
        if (isFinishingSelf) return
        finishJob?.cancel()
        finishJob = lifecycleScope.launch {
            delay(delayMs)
            finishSilently()
        }
    }

    private fun finishSilently() {
        if (isFinishingSelf || isFinishing || isDestroyed) return
        isFinishingSelf = true
        finish()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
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
