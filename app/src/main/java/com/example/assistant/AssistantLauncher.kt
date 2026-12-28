package com.example.assistant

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
            Intent(RecognizerIntent.ACTION_VOICE_SEARCH_HANDS_FREE),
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

        // Also check explicitly queried well-known assistant packages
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
        PodVoiceRuntimeBus.log("TRIGGER", "Получен сигнал удержания: $source", EventSeverity.TRIGGER)

        if (settings.hapticFeedbackEnabled) {
            performSubtleHaptic(context)
        }

        if (settings.routeBluetoothScoMic) {
            routeAudioToBluetoothSco(context)
        }

        if (settings.activationChimeEnabled) {
            withContext(Dispatchers.Default) {
                playSiriStyleActivationChime()
            }
        }

        if (settings.triggerDelayMs > 0) {
            delay(settings.triggerDelayMs.toLong())
        }

        val launched = withContext(Dispatchers.Main) {
            launchTargetAssistantIntent(context, settings)
        }

        if (launched) {
            PodVoiceRuntimeBus.log(
                "ASSIST",
                "Голосовой ассистент успешно вызван (${settings.targetAssistant.id})",
                EventSeverity.SUCCESS,
            )
        } else {
            PodVoiceRuntimeBus.log(
                "ASSIST",
                "Не найден подходящий ассистент на устройстве. Проверьте настройки ассистента.",
                EventSeverity.ERROR,
            )
        }
        return launched
    }

    private fun launchTargetAssistantIntent(context: Context, settings: PodVoiceSettings): Boolean {
        val candidates = buildCandidateIntents(context, settings)
        for (intent in candidates) {
            // Avoid recursively launching our own VoiceTriggerActivity
            val resolved = context.packageManager.resolveActivity(intent, 0)
            if (resolved?.activityInfo?.packageName == context.packageName) {
                continue
            }
            try {
                context.startActivity(intent)
                return true
            } catch (_: Exception) {
                // Try next fallback candidate
            }
        }
        return false
    }

    private fun buildCandidateIntents(context: Context, settings: PodVoiceSettings): List<Intent> {
        val list = mutableListOf<Intent>()
        val flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP

        fun addForPackage(pkg: String) {
            if (!isPackageInstalled(context.packageManager, pkg)) return
            list.add(Intent(Intent.ACTION_VOICE_COMMAND).setPackage(pkg).addFlags(flags))
            list.add(Intent(Intent.ACTION_ASSIST).setPackage(pkg).addFlags(flags))
            list.add(Intent(RecognizerIntent.ACTION_VOICE_SEARCH_HANDS_FREE).setPackage(pkg).addFlags(flags))
            context.packageManager.getLaunchIntentForPackage(pkg)?.let { launch ->
                list.add(launch.addFlags(flags))
            }
        }

        when (settings.targetAssistant) {
            TargetAssistantType.GOOGLE_GEMINI -> {
                addForPackage(PKG_GOOGLE)
                addForPackage(PKG_GEMINI)
            }
            TargetAssistantType.SAMSUNG_BIXBY -> {
                addForPackage(PKG_BIXBY)
            }
            TargetAssistantType.CUSTOM_PACKAGE -> {
                if (settings.customAssistantPackage.isNotBlank()) {
                    addForPackage(settings.customAssistantPackage)
                }
            }
            TargetAssistantType.SYSTEM_DEFAULT -> {
                // Prefer non-self handlers for ASSIST / VOICE_SEARCH_HANDS_FREE
                val defaultHandsFree = Intent(RecognizerIntent.ACTION_VOICE_SEARCH_HANDS_FREE)
                    .putExtra(RecognizerIntent.EXTRA_SECURE, false)
                    .addFlags(flags)
                list.add(defaultHandsFree)
                list.add(Intent(Intent.ACTION_ASSIST).addFlags(flags))
            }
        }

        // Universal fallbacks (excluding self)
        val installedAssistants = discoverInstalledAssistants(context)
        for (assistant in installedAssistants) {
            list.add(Intent(Intent.ACTION_VOICE_COMMAND).setPackage(assistant.packageName).addFlags(flags))
            list.add(Intent(Intent.ACTION_ASSIST).setPackage(assistant.packageName).addFlags(flags))
        }
        list.add(Intent(RecognizerIntent.ACTION_WEB_SEARCH).addFlags(flags))

        return list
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
