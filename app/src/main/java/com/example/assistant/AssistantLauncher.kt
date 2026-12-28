package com.example.assistant

import android.app.Activity
import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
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

object AssistantLauncher {

    private const val PKG_GOOGLE = "com.google.android.googlequicksearchbox"
    private const val PKG_GEMINI = "com.google.android.apps.bard"
    private const val PKG_BIXBY = "com.samsung.android.bixby.agent"

    private const val DEBOUNCE_WINDOW_MS = 1200L

    @Volatile
    private var lastLaunchedAtMs = 0L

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
     * so the screen wakes cleanly and the Assistant opens from a foreground Activity context.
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
     * Prefer passing a foreground Activity context (VoiceTriggerActivity or MainActivity).
     */
    suspend fun triggerAssistant(
        context: Context,
        settings: PodVoiceSettings,
        source: String,
        bypassDebounce: Boolean = false,
    ): Boolean {
        val now = System.currentTimeMillis()
        if (!bypassDebounce && now - lastLaunchedAtMs < DEBOUNCE_WINDOW_MS) {
            PodVoiceRuntimeBus.log("TRIGGER", "Повторный импульс ($source) отфильтрован", EventSeverity.INFO)
            return false
        }
        lastLaunchedAtMs = now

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

        if (settings.routeBluetoothScoMic) {
            routeAudioToBluetoothSco(context)
        } else {
            clearStaleScoIfHeld(context)
        }

        if (settings.activationChimeEnabled) {
            withContext(Dispatchers.Default) {
                playSiriStyleActivationChime()
            }
        }

        if (settings.triggerDelayMs > 0) {
            delay(settings.triggerDelayMs.toLong())
        }

        val launchedComponent = withContext(Dispatchers.Main) {
            launchTargetAssistantIntent(context, settings)
        }

        if (launchedComponent != null) {
            PodVoiceRuntimeBus.log(
                "ASSIST",
                "Открыт ассистент: $launchedComponent",
                EventSeverity.SUCCESS,
            )
            return true
        } else {
            PodVoiceRuntimeBus.log(
                "ASSIST",
                "Не найден подходящий ассистент на устройстве. Проверьте настройки ассистента.",
                EventSeverity.ERROR,
            )
            return false
        }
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
        val isActivityContext = context is Activity
        val candidates = buildCandidateIntents(context, settings, addNewTaskFlag = !isActivityContext)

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
                    context.startActivity(intent, opts.toBundle())
                } else {
                    context.startActivity(intent)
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
     * Prioritizes Intent.ACTION_VOICE_COMMAND, which invokes the floating Gemini / Assistant
     * voice overlay (identical to holding the Power button on Samsung S22) instead of
     * Intent.ACTION_ASSIST on Google App which opens the main Google Search feed.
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
                Intent(Intent.ACTION_VOICE_COMMAND)
                    .setPackage(pkg)
                    .withBaseFlags()
            )
            list.add(
                Intent(Intent.ACTION_ASSIST)
                    .setPackage(pkg)
                    .withBaseFlags()
            )
            context.packageManager.getLaunchIntentForPackage(pkg)?.let { launch ->
                list.add(launch.withBaseFlags())
            }
        }

        when (settings.targetAssistant) {
            TargetAssistantType.GOOGLE_GEMINI -> {
                // 1. Pure ACTION_VOICE_COMMAND (now that VoiceTriggerActivity doesn't intercept it)
                //    routes directly to Samsung's configured Power-button Gemini Voice Overlay!
                if (isPackageInstalled(context.packageManager, PKG_GOOGLE)) {
                    list.add(
                        Intent(Intent.ACTION_VOICE_COMMAND)
                            .setPackage(PKG_GOOGLE)
                            .withBaseFlags()
                    )
                }
                list.add(Intent(Intent.ACTION_VOICE_COMMAND).withBaseFlags())
                if (isPackageInstalled(context.packageManager, PKG_GEMINI)) {
                    list.add(
                        Intent(Intent.ACTION_VOICE_COMMAND)
                            .setPackage(PKG_GEMINI)
                            .withBaseFlags()
                    )
                    context.packageManager.getLaunchIntentForPackage(PKG_GEMINI)?.let { launch ->
                        list.add(launch.withBaseFlags())
                    }
                }
            }

            TargetAssistantType.GEMINI_APP -> {
                if (isPackageInstalled(context.packageManager, PKG_GEMINI)) {
                    context.packageManager.getLaunchIntentForPackage(PKG_GEMINI)?.let { launch ->
                        list.add(launch.withBaseFlags())
                    }
                }
                list.add(Intent(Intent.ACTION_VOICE_COMMAND).withBaseFlags())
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
                // Unscoped ACTION_VOICE_COMMAND invokes the system Power-button voice assistant
                list.add(Intent(Intent.ACTION_VOICE_COMMAND).withBaseFlags())
                if (isPackageInstalled(context.packageManager, PKG_GOOGLE)) {
                    list.add(
                        Intent(Intent.ACTION_VOICE_COMMAND)
                            .setPackage(PKG_GOOGLE)
                            .withBaseFlags()
                    )
                }
                if (isPackageInstalled(context.packageManager, PKG_GEMINI)) {
                    context.packageManager.getLaunchIntentForPackage(PKG_GEMINI)?.let { launch ->
                        list.add(launch.withBaseFlags())
                    }
                }
            }
        }

        // Universal voice command fallback
        list.add(Intent(Intent.ACTION_VOICE_COMMAND).withBaseFlags())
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
     * Synthesizes a clean, subtle Siri-inspired rising dual-tone harmonic chime (G5 -> C6)
     * with smooth attack/release envelopes routed directly through the earbuds audio stream.
     */
    private fun playSiriStyleActivationChime() {
        val sampleRate = 24000
        val tone1Ms = 75
        val gapMs = 28
        val tone2Ms = 115
        val totalSamples = ((tone1Ms + gapMs + tone2Ms) * sampleRate) / 1000
        val pcm = ShortArray(totalSamples)

        val tone1Samples = (tone1Ms * sampleRate) / 1000
        val gapSamples = (gapMs * sampleRate) / 1000
        val tone2Samples = totalSamples - tone1Samples - gapSamples

        fun writeNote(offset: Int, length: Int, freqHz: Double) {
            for (i in 0 until length) {
                val t = i.toDouble() / sampleRate
                val progress = i.toDouble() / length
                val envelope = when {
                    progress < 0.14 -> progress / 0.14
                    progress > 0.65 -> (1.0 - progress) / 0.35
                    else -> 1.0
                }.coerceIn(0.0, 1.0)
                val fundamental = sin(2.0 * PI * freqHz * t)
                val softHarmonic = 0.22 * sin(2.0 * PI * (freqHz * 2.0) * t)
                val sample = ((fundamental + softHarmonic) * envelope * 0.32 * Short.MAX_VALUE).toInt()
                pcm[offset + i] = sample.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            }
        }

        writeNote(0, tone1Samples, 783.99) // G5
        writeNote(tone1Samples + gapSamples, tone2Samples, 1046.50) // C6

        var track: AudioTrack? = null
        try {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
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
            track.write(pcm, 0, pcm.size)
            track.play()
            Thread.sleep((tone1Ms + gapMs + tone2Ms + 30).toLong())
        } catch (_: Exception) {
            // Audio chime is non-fatal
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
