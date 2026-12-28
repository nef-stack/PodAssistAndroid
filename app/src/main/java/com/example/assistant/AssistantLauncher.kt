package com.example.assistant

import android.app.Activity
import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.speech.RecognizerIntent
import com.example.VoiceTriggerActivity
import com.example.bluetooth.CompanionBridgeHelper
import com.example.data.EventSeverity
import com.example.data.PodVoiceRuntimeBus
import com.example.data.PodVoiceSettings
import com.example.data.TargetAssistantType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.sin

data class DiscoveredAssistant(
    val packageName: String,
    val label: String,
)

data class AssistantLaunchOutcome(
    val success: Boolean,
    val usedSystemAssistOverlay: Boolean = false,
)

object AssistantLauncher {

    private const val PKG_GOOGLE = "com.google.android.googlequicksearchbox"
    private const val PKG_GEMINI = "com.google.android.apps.bard"
    private const val PKG_BIXBY = "com.samsung.android.bixby.agent"

    private const val DEBOUNCE_WINDOW_MS = 1200L

    @Volatile
    private var lastLaunchedAtMs = 0L

    @Volatile
    var lastAssistantLaunchAtMs: Long = 0L
        private set

    @Volatile
    var lastSelfScoRequestAtMs: Long = 0L
        private set

    fun discoverInstalledAssistants(context: Context): List<DiscoveredAssistant> {
        val pm = context.packageManager
        val ownPackage = context.packageName
        val discovered = linkedMapOf<String, DiscoveredAssistant>()

        val queryIntents = listOf(
            Intent(Intent.ACTION_ASSIST),
            Intent(Intent.ACTION_VOICE_COMMAND),
        )

        for (intent in queryIntents) {
            val matches = try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
                } else {
                    @Suppress("DEPRECATION")
                    pm.queryIntentActivities(intent, 0)
                }
            } catch (_: Exception) {
                emptyList()
            }

            for (resolve in matches) {
                val pkg = resolve.activityInfo?.packageName ?: continue
                if (pkg == ownPackage) continue
                if (!discovered.containsKey(pkg)) {
                    val label = resolve.loadLabel(pm)?.toString()?.takeIf { it.isNotBlank() } ?: pkg
                    discovered[pkg] = DiscoveredAssistant(packageName = pkg, label = label)
                }
            }
        }

        val knownPackages = listOf(
            PKG_GEMINI,
            PKG_GOOGLE,
            PKG_BIXBY,
            "ai.perplexity.app.android",
            "com.openai.chatgpt",
        )
        for (pkg in knownPackages) {
            if (!discovered.containsKey(pkg) && isPackageInstalled(pm, pkg)) {
                val appInfo = try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        pm.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(0))
                    } else {
                        @Suppress("DEPRECATION")
                        pm.getApplicationInfo(pkg, 0)
                    }
                } catch (_: Exception) {
                    null
                }
                val label = appInfo?.let { pm.getApplicationLabel(it).toString() } ?: pkg
                discovered[pkg] = DiscoveredAssistant(packageName = pkg, label = label)
            }
        }

        return discovered.values.toList()
    }

    /**
     * Invoked from AirPodsBridgeService when a gesture fires in the background.
     * Hands off to VoiceTriggerActivity (allowed via CompanionDeviceManager BAL exemption)
     * so the screen wakes cleanly and the Assistant opens from a focused foreground Activity.
     */
    suspend fun triggerFromBackground(
        context: Context,
        settings: PodVoiceSettings,
        source: String,
        onStartHfpVoiceRecognition: (() -> Boolean)? = null,
    ): Boolean {
        val now = System.currentTimeMillis()
        if (now - lastLaunchedAtMs < DEBOUNCE_WINDOW_MS) {
            PodVoiceRuntimeBus.log("TRIGGER", "Повторный импульс ($source) отфильтрован", EventSeverity.INFO)
            return false
        }
        lastLaunchedAtMs = now
        lastAssistantLaunchAtMs = now

        val hasCompanion = CompanionBridgeHelper.hasActiveAssociation(context)
        PodVoiceRuntimeBus.updateState {
            it.copy(
                lastTriggerSource = source,
                lastTriggerTimestampMs = now,
            )
        }
        PodVoiceRuntimeBus.log(
            "TRIGGER",
            "Сигнал из фона: $source (Companion=$hasCompanion)",
            EventSeverity.TRIGGER,
        )

        if (!hasCompanion && onStartHfpVoiceRecognition != null) {
            val hfpStarted = onStartHfpVoiceRecognition()
            if (hfpStarted) {
                PodVoiceRuntimeBus.log(
                    "HFP-VR",
                    "Запущен системный Bluetooth Voice Recognition (HFP)",
                    EventSeverity.SUCCESS,
                )
            } else {
                PodVoiceRuntimeBus.log(
                    "BAL",
                    "Нет привязки CompanionDeviceManager — нажмите «Привязать» на вкладке Пульт.",
                    EventSeverity.WARNING,
                )
            }
        }

        val trampolineLaunched = withContext(Dispatchers.Main) {
            launchVoiceTriggerTrampoline(context, source)
        }

        if (!trampolineLaunched) {
            return triggerAssistant(
                context = context,
                settings = settings,
                source = source,
                bypassDebounce = true,
            )
        }
        return true
    }

    /**
     * Triggers haptic/chime and launches the configured voice assistant visibly.
     * Prefer passing a focused foreground Activity context (VoiceTriggerActivity or MainActivity)
     * so Activity.showAssist(null) can summon the native Power-button Gemini voice overlay.
     */
    suspend fun triggerAssistant(
        context: Context,
        settings: PodVoiceSettings,
        source: String,
        bypassDebounce: Boolean = false,
    ): Boolean {
        return triggerAssistantWithOutcome(context, settings, source, bypassDebounce).success
    }

    suspend fun triggerAssistantWithOutcome(
        context: Context,
        settings: PodVoiceSettings,
        source: String,
        bypassDebounce: Boolean = false,
    ): AssistantLaunchOutcome {
        val now = System.currentTimeMillis()
        if (!bypassDebounce && now - lastLaunchedAtMs < DEBOUNCE_WINDOW_MS) {
            PodVoiceRuntimeBus.log("TRIGGER", "Повторный импульс ($source) отфильтрован", EventSeverity.INFO)
            return AssistantLaunchOutcome(success = false)
        }
        lastLaunchedAtMs = now
        lastAssistantLaunchAtMs = now

        PodVoiceRuntimeBus.updateState {
            it.copy(
                lastTriggerSource = source,
                lastTriggerTimestampMs = now,
            )
        }
        PodVoiceRuntimeBus.log("TRIGGER", "Вызов ассистента: $source", EventSeverity.TRIGGER)

        if (settings.hapticFeedbackEnabled) {
            performSubtleHaptic(context)
        }

        val prefersSystemOverlay = settings.targetAssistant == TargetAssistantType.GOOGLE_GEMINI ||
            settings.targetAssistant == TargetAssistantType.SYSTEM_DEFAULT

        if (prefersSystemOverlay) {
            // Never hold AudioManager.setCommunicationDevice(SCO) from PodVoice before showAssist:
            // on Android 12+ it locks the AirPods mic exclusively to PodVoice so Gemini gets silence.
            clearStaleScoIfHeld(context)
        } else if (settings.routeBluetoothScoMic) {
            routeAudioToBluetoothSco(context)
        } else {
            clearStaleScoIfHeld(context)
        }

        if (settings.activationChimeEnabled) {
            withContext(Dispatchers.Default) {
                playSiriStyleActivationChime(context)
            }
        }

        if (settings.triggerDelayMs > 0) {
            delay(settings.triggerDelayMs.toLong())
        }

        // Refresh timestamp right before invoking the assistant so when Gemini opens the
        // AirPods Bluetooth SCO microphone while listening, AirPodsBridgeService won't re-trigger.
        lastAssistantLaunchAtMs = System.currentTimeMillis()

        if (prefersSystemOverlay) {
            val activity = context.findActivity()
            if (activity != null) {
                val overlayShown = tryShowSystemAssistOverlay(activity)
                if (overlayShown) {
                    lastAssistantLaunchAtMs = System.currentTimeMillis()
                    PodVoiceRuntimeBus.log(
                        "ASSIST",
                        "Вызван голосовой оверлей ассистента (showAssist, invocation_type=6)",
                        EventSeverity.SUCCESS,
                    )
                    return AssistantLaunchOutcome(success = true, usedSystemAssistOverlay = true)
                } else {
                    PodVoiceRuntimeBus.log(
                        "ASSIST",
                        "Activity.showAssist вернул false — переход к резервному запуску",
                        EventSeverity.WARNING,
                    )
                }
            } else {
                PodVoiceRuntimeBus.log(
                    "ASSIST",
                    "Нет активного окна для showAssist — резервный запуск через Intent",
                    EventSeverity.WARNING,
                )
            }
        }

        val launchedComponent = withContext(Dispatchers.Main) {
            launchTargetAssistantIntent(context, settings)
        }

        if (launchedComponent != null) {
            lastAssistantLaunchAtMs = System.currentTimeMillis()
            PodVoiceRuntimeBus.log(
                "ASSIST",
                "Открыт ассистент: $launchedComponent",
                EventSeverity.SUCCESS,
            )
            return AssistantLaunchOutcome(success = true, usedSystemAssistOverlay = false)
        } else {
            PodVoiceRuntimeBus.log(
                "ASSIST",
                "Не найден подходящий ассистент на устройстве. Проверьте настройки ассистента.",
                EventSeverity.ERROR,
            )
            return AssistantLaunchOutcome(success = false, usedSystemAssistOverlay = false)
        }
    }

    /**
     * Invokes Android's public Activity.showAssist(Bundle) with the AOSP PhoneWindowManager
     * Power-button long-press metadata (invocation_type = 6, invocation_time_ms), which signals
     * Gemini / Google VoiceInteractionSession to immediately open in active microphone listening
     * mode rather than passive idle mode.
     * Retries once after a brief delay if the window focus transition on One UI is still settling.
     */
    private suspend fun tryShowSystemAssistOverlay(activity: Activity): Boolean {
        val firstAttempt = withContext(Dispatchers.Main) {
            if (activity.isFinishing || activity.isDestroyed) {
                false
            } else {
                try {
                    activity.showAssist(buildPowerButtonAssistArgs())
                } catch (e: Exception) {
                    PodVoiceRuntimeBus.log(
                        "ASSIST",
                        "Ошибка showAssist: ${e.javaClass.simpleName}",
                        EventSeverity.WARNING,
                    )
                    false
                }
            }
        }
        if (firstAttempt) return true

        delay(140)
        return withContext(Dispatchers.Main) {
            if (activity.isFinishing || activity.isDestroyed) {
                false
            } else {
                try {
                    activity.showAssist(buildPowerButtonAssistArgs())
                } catch (_: Exception) {
                    false
                }
            }
        }
    }

    private fun buildPowerButtonAssistArgs(): Bundle = Bundle().apply {
        // AssistUtils.INVOCATION_TYPE_POWER_BUTTON_LONG_PRESS = 6
        putInt("invocation_type", 6)
        putLong("invocation_time_ms", SystemClock.elapsedRealtime())
    }

    private fun Context.findActivity(): Activity? {
        var current: Context? = this
        while (current is ContextWrapper) {
            if (current is Activity) return current
            current = current.baseContext
        }
        return current as? Activity
    }

    private fun launchVoiceTriggerTrampoline(context: Context, source: String): Boolean {
        val intent = Intent(context, VoiceTriggerActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_NO_ANIMATION
            )
            putExtra(VoiceTriggerActivity.EXTRA_FROM_BRIDGE, true)
            putExtra(VoiceTriggerActivity.EXTRA_SOURCE, source)
        }

        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val options = ActivityOptions.makeBasic()
                    .setPendingIntentBackgroundActivityStartMode(
                        ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                    )
                val pi = PendingIntent.getActivity(
                    context,
                    9021,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                pi.send(context, 0, null, null, null, null, options.toBundle())
            } else {
                context.startActivity(intent)
            }
            true
        } catch (e: Exception) {
            PodVoiceRuntimeBus.log(
                "BAL",
                "Не удалось открыть окно пробуждения: ${e.localizedMessage}",
                EventSeverity.WARNING,
            )
            false
        }
    }

    private fun launchTargetAssistantIntent(context: Context, settings: PodVoiceSettings): String? {
        val pm = context.packageManager
        val activity = context.findActivity()
        val isActivityContext = activity != null
        val launchCtx: Context = activity ?: context
        val candidates = buildCandidateIntents(launchCtx, settings, addNewTaskFlag = !isActivityContext)

        for (intent in candidates) {
            val resolved = try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.resolveActivity(
                        intent,
                        PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()),
                    )
                } else {
                    @Suppress("DEPRECATION")
                    pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
                }
            } catch (_: Exception) {
                null
            } ?: continue

            val activityInfo = resolved.activityInfo ?: continue
            val resolvedPkg = activityInfo.packageName ?: continue
            if (resolvedPkg == context.packageName) continue
            if (resolvedPkg == "android" && intent.`package` != null) continue

            try {
                if (!isActivityContext && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    val opts = ActivityOptions.makeBasic()
                        .setPendingIntentBackgroundActivityStartMode(
                            ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                        )
                    launchCtx.startActivity(intent, opts.toBundle())
                } else {
                    launchCtx.startActivity(intent)
                }
                val shortClass = activityInfo.name.substringAfterLast('.')
                val actionShort = intent.action?.substringAfterLast('.') ?: "LAUNCH"
                return "$resolvedPkg/$shortClass ($actionShort)"
            } catch (e: Exception) {
                PodVoiceRuntimeBus.log(
                    "ASSIST",
                    "Пропуск $resolvedPkg (${intent.action?.substringAfterLast('.')}): ${e.javaClass.simpleName}",
                    EventSeverity.WARNING,
                )
            }
        }
        return null
    }

    /**
     * Fallback intents used when Activity.showAssist(null) is not applicable (e.g., explicit
     * Gemini App, Bixby, Custom package) or returned false.
     * Deliberately avoids ACTION_VOICE_COMMAND on Google App (HandsFreeActivity), which is a
     * non-interactive no-op stub on modern Samsung Galaxy S22 + Gemini builds.
     */
    private fun buildCandidateIntents(
        context: Context,
        settings: PodVoiceSettings,
        addNewTaskFlag: Boolean,
    ): List<Intent> {
        val list = mutableListOf<Intent>()
        val baseFlags = if (addNewTaskFlag) Intent.FLAG_ACTIVITY_NEW_TASK else 0

        fun Intent.withBaseFlags(): Intent = apply {
            if (baseFlags != 0) addFlags(baseFlags)
        }

        fun addVoiceForPackage(pkg: String) {
            if (!isPackageInstalled(context.packageManager, pkg)) return
            list.add(
                Intent(Intent.ACTION_ASSIST)
                    .setPackage(pkg)
                    .withBaseFlags()
            )
            list.add(
                Intent(Intent.ACTION_VOICE_COMMAND)
                    .setPackage(pkg)
                    .withBaseFlags()
            )
            context.packageManager.getLaunchIntentForPackage(pkg)?.let { launch ->
                list.add(launch.withBaseFlags())
            }
        }

        when (settings.targetAssistant) {
            TargetAssistantType.GOOGLE_GEMINI -> {
                if (isPackageInstalled(context.packageManager, PKG_GEMINI)) {
                    context.packageManager.getLaunchIntentForPackage(PKG_GEMINI)?.let { launch ->
                        list.add(launch.withBaseFlags())
                    }
                }
                list.add(Intent(Intent.ACTION_ASSIST).withBaseFlags())
            }

            TargetAssistantType.GEMINI_APP -> {
                if (isPackageInstalled(context.packageManager, PKG_GEMINI)) {
                    context.packageManager.getLaunchIntentForPackage(PKG_GEMINI)?.let { launch ->
                        list.add(launch.withBaseFlags())
                    }
                }
                list.add(Intent(Intent.ACTION_ASSIST).withBaseFlags())
            }

            TargetAssistantType.SAMSUNG_BIXBY -> {
                addVoiceForPackage(PKG_BIXBY)
            }

            TargetAssistantType.CUSTOM_PACKAGE -> {
                if (settings.customAssistantPackage.isNotBlank()) {
                    addVoiceForPackage(settings.customAssistantPackage)
                }
            }

            TargetAssistantType.SYSTEM_DEFAULT -> {
                list.add(Intent(Intent.ACTION_ASSIST).withBaseFlags())
                if (isPackageInstalled(context.packageManager, PKG_GEMINI)) {
                    context.packageManager.getLaunchIntentForPackage(PKG_GEMINI)?.let { launch ->
                        list.add(launch.withBaseFlags())
                    }
                }
            }
        }

        list.add(Intent(RecognizerIntent.ACTION_WEB_SEARCH).withBaseFlags())
        return list
    }

    private fun clearStaleScoIfHeld(context: Context) {
        val audioManager = context.getSystemService(AudioManager::class.java) ?: return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (audioManager.communicationDevice != null) {
                    audioManager.clearCommunicationDevice()
                }
            } else {
                @Suppress("DEPRECATION")
                if (audioManager.isBluetoothScoOn) {
                    audioManager.stopBluetoothSco()
                    audioManager.isBluetoothScoOn = false
                }
            }
        } catch (_: Exception) {
            // ignore
        }
    }

    private fun routeAudioToBluetoothSco(context: Context) {
        val audioManager = context.getSystemService(AudioManager::class.java) ?: return
        lastSelfScoRequestAtMs = System.currentTimeMillis()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val btDevice = audioManager.availableCommunicationDevices.firstOrNull { device ->
                    device.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                        device.type == AudioDeviceInfo.TYPE_BLE_HEADSET
                }
                if (btDevice != null) {
                    val ok = audioManager.setCommunicationDevice(btDevice)
                    PodVoiceRuntimeBus.log(
                        "AUDIO",
                        if (ok) "Аудиоканал переключён на микрофон ${btDevice.productName}" else "Не удалось переключить SCO",
                        if (ok) EventSeverity.INFO else EventSeverity.WARNING,
                    )
                }
            } else {
                @Suppress("DEPRECATION")
                if (audioManager.isBluetoothScoAvailableOffCall && !audioManager.isBluetoothScoOn) {
                    audioManager.startBluetoothSco()
                    audioManager.isBluetoothScoOn = true
                }
            }
        } catch (e: Exception) {
            PodVoiceRuntimeBus.log("AUDIO", "Ошибка маршрутизации SCO: ${e.message}", EventSeverity.WARNING)
        }
    }

    private fun performSubtleHaptic(context: Context) {
        try {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Vibrator::class.java)
            } ?: return

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                vibrator.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK))
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createOneShot(28, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(28)
            }
        } catch (_: Exception) {
            // Haptics are optional
        }
    }

    /**
     * Synthesizes a crisp Siri-inspired rising dual-tone harmonic chime (G5 -> C6) routed
     * via USAGE_MEDIA directly to Bluetooth A2DP earbuds (AirPods 4). Includes a short silent
     * lead-in to wake an idle A2DP codec and a silent flush tail so the Bluetooth audio buffer
     * delivers the full chime before release — works even when the phone ringer is on Vibrate.
     */
    private fun playSiriStyleActivationChime(context: Context) {
        val sampleRate = 48000
        val leadInMs = 130
        val tone1Ms = 85
        val gapMs = 25
        val tone2Ms = 130
        val tailMs = 200
        val totalMs = leadInMs + tone1Ms + gapMs + tone2Ms + tailMs

        val leadInSamples = (leadInMs * sampleRate) / 1000
        val tone1Samples = (tone1Ms * sampleRate) / 1000
        val gapSamples = (gapMs * sampleRate) / 1000
        val tone2Samples = (tone2Ms * sampleRate) / 1000
        val tailSamples = (tailMs * sampleRate) / 1000
        val totalSamples = leadInSamples + tone1Samples + gapSamples + tone2Samples + tailSamples
        val pcm = ShortArray(totalSamples)

        fun writeNote(offset: Int, length: Int, freqHz: Double) {
            for (i in 0 until length) {
                val t = i.toDouble() / sampleRate
                val progress = i.toDouble() / length
                val envelope = when {
                    progress < 0.12 -> progress / 0.12
                    progress > 0.62 -> (1.0 - progress) / 0.38
                    else -> 1.0
                }.coerceIn(0.0, 1.0)
                val fundamental = sin(2.0 * PI * freqHz * t)
                val softHarmonic = 0.25 * sin(2.0 * PI * (freqHz * 2.0) * t)
                val sample = ((fundamental + softHarmonic) * envelope * 0.65 * Short.MAX_VALUE).toInt()
                pcm[offset + i] = sample.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            }
        }

        val tone1Start = leadInSamples
        val tone2Start = tone1Start + tone1Samples + gapSamples
        writeNote(tone1Start, tone1Samples, 783.99) // G5
        writeNote(tone2Start, tone2Samples, 1046.50) // C6

        var track: AudioTrack? = null
        try {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(sampleRate)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build()
            track = AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(format)
                .setBufferSizeInBytes(pcm.size * 2)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()

            val audioManager = context.getSystemService(AudioManager::class.java)
            val btOutput = audioManager
                ?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                ?.firstOrNull { dev ->
                    dev.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                        dev.type == AudioDeviceInfo.TYPE_BLE_HEADSET
                }
            if (btOutput != null) {
                track.preferredDevice = btOutput
            }

            track.write(pcm, 0, pcm.size)
            track.play()

            val deadlineMs = System.currentTimeMillis() + totalMs + 140L
            while (System.currentTimeMillis() < deadlineMs) {
                if (track.playbackHeadPosition >= totalSamples) break
                Thread.sleep(20)
            }
        } catch (e: Exception) {
            PodVoiceRuntimeBus.log("AUDIO", "Ошибка сигнала активации: ${e.message}", EventSeverity.WARNING)
        } finally {
            try {
                track?.stop()
                track?.release()
            } catch (_: Exception) {
                // ignore
            }
        }
    }

    private fun isPackageInstalled(pm: PackageManager, packageName: String): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(packageName, 0)
            }
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }
}
