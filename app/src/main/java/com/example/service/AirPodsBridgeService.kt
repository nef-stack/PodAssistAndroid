package com.example.service

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.media.AudioTrack
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.KeyEvent
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.assistant.AssistantLauncher
import com.example.bluetooth.AppleBleParser
import com.example.bluetooth.BluetoothDeviceInspector
import com.example.data.EventSeverity
import com.example.data.PodVoiceRuntimeBus
import com.example.data.PodVoiceSettings
import com.example.data.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AirPodsBridgeService : Service() {

    companion object {
        const val ACTION_START = "com.example.action.START_BRIDGE"
        const val ACTION_STOP = "com.example.action.STOP_BRIDGE"
        const val ACTION_MANUAL_TRIGGER = "com.example.action.MANUAL_TRIGGER"

        private const val NOTIFICATION_CHANNEL_ID = "podvoice_airpods_bridge"
        private const val NOTIFICATION_ID = 4042
        private const val SELF_SCO_IGNORE_WINDOW_MS = 25_000L
        private const val ACTION_BATTERY_LEVEL_CHANGED = "android.bluetooth.device.action.BATTERY_LEVEL_CHANGED"
        private const val EXTRA_BATTERY_LEVEL = "android.bluetooth.device.extra.BATTERY_LEVEL"

        fun start(context: Context): Boolean {
            if (!BluetoothDeviceInspector.hasBluetoothConnectPermission(context)) {
                PodVoiceRuntimeBus.log(
                    "SERVICE",
                    "Невозможно запустить мост без разрешения BLUETOOTH_CONNECT",
                    EventSeverity.WARNING,
                )
                return false
            }
            val intent = Intent(context, AirPodsBridgeService::class.java).apply {
                action = ACTION_START
            }
            return try {
                ContextCompat.startForegroundService(context, intent)
                true
            } catch (e: Exception) {
                PodVoiceRuntimeBus.log("SERVICE", "Ошибка запуска службы: ${e.message}", EventSeverity.ERROR)
                false
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, AirPodsBridgeService::class.java).apply {
                action = ACTION_STOP
            }
            try {
                context.startService(intent)
            } catch (_: Exception) {
                context.stopService(Intent(context, AirPodsBridgeService::class.java))
            }
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var settingsRepository: SettingsRepository

    @Volatile
    private var currentSettings: PodVoiceSettings = PodVoiceSettings()

    private var headsetProxy: BluetoothHeadset? = null
    private var mediaSession: MediaSession? = null
    private var bleScanner: BluetoothLeScanner? = null
    private var isBleScanning = false
    private var receiversRegistered = false
    private var playbackCallbackRegistered = false
    private var claimPriorityJob: Job? = null
    private var forwardRestoreJob: Job? = null
    @Volatile
    private var isPlayingSilentClaim = false
    @Volatile
    private var isForwardingMediaKey = false
    @Volatile
    private var lastSilentClaimAtMs = 0L
    private var lastLoggedProxyActiveAtMs = 0L
    private var lastLoggedBleModelHex: String? = null
    private var lastBleRssi = Int.MIN_VALUE
    private var lastBleTimestampMs = 0L

    private val audioPlaybackCallback: AudioManager.AudioPlaybackCallback? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            object : AudioManager.AudioPlaybackCallback() {
                override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>) {
                    if (!currentSettings.triplePressTriggerEnabled || !currentSettings.interceptDuringMusicEnabled) return
                    if (isPlayingSilentClaim || isForwardingMediaKey) return
                    val now = System.currentTimeMillis()
                    if (now - lastSilentClaimAtMs < 2400L) return
                    if (now - AssistantLauncher.lastAssistantLaunchAtMs < 3500L) return

                    val hasMediaUsage = configs.any { cfg ->
                        cfg.audioAttributes.usage == AudioAttributes.USAGE_MEDIA
                    }
                    if (hasMediaUsage && isThirdPartyMusicPlaying()) {
                        scheduleMediaButtonPriorityClaim()
                    }
                }
            }
        } else {
            null
        }

    private val headsetProxyListener = object : BluetoothProfile.ServiceListener {
        @SuppressLint("MissingPermission")
        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
            if (profile == BluetoothProfile.HEADSET && proxy is BluetoothHeadset) {
                headsetProxy = proxy
                val connected = try {
                    proxy.connectedDevices.orEmpty()
                } catch (_: SecurityException) {
                    emptyList()
                }
                val match = connected.firstOrNull { matchesSelectedOrAirPods(it) } ?: connected.firstOrNull()
                if (match != null) {
                    val name = safeDeviceName(match)
                    val hfpBattery = BluetoothDeviceInspector.readHfpBatteryLevel(match)
                    PodVoiceRuntimeBus.updateState {
                        it.copy(
                            hfpConnected = true,
                            connectedDeviceName = name,
                            connectedDeviceAddress = match.address,
                            overallBatteryPercent = hfpBattery ?: it.overallBatteryPercent,
                        )
                    }
                    val batSuffix = if (hfpBattery != null) " (заряд $hfpBattery%)" else ""
                    PodVoiceRuntimeBus.log("HFP", "Активный профиль HFP обнаружен: $name$batSuffix", EventSeverity.SUCCESS)
                    updateOngoingNotification()
                }
            }
        }

        override fun onServiceDisconnected(profile: Int) {
            if (profile == BluetoothProfile.HEADSET) {
                headsetProxy = null
            }
        }
    }

    private val bluetoothEventReceiver = object : BroadcastReceiver() {
        @SuppressLint("MissingPermission")
        override fun onReceive(context: Context, intent: Intent) {
            val action = intent.action ?: return
            val device: BluetoothDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
            }

            when (action) {
                BluetoothAdapter.ACTION_STATE_CHANGED -> {
                    val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                    val enabled = state == BluetoothAdapter.STATE_ON
                    PodVoiceRuntimeBus.updateState { it.copy(bluetoothEnabled = enabled) }
                    PodVoiceRuntimeBus.log(
                        "BT",
                        if (enabled) "Bluetooth включён" else "Bluetooth выключен",
                        EventSeverity.INFO,
                    )
                    if (enabled) startBleTelemetryScan() else stopBleTelemetryScan()
                    refreshConnectedDevices()
                }

                BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED -> {
                    val state = intent.getIntExtra(BluetoothProfile.EXTRA_STATE, BluetoothProfile.STATE_DISCONNECTED)
                    val connected = state == BluetoothProfile.STATE_CONNECTED
                    if (matchesSelectedOrAirPods(device)) {
                        val name = safeDeviceName(device)
                        PodVoiceRuntimeBus.updateState {
                            it.copy(
                                hfpConnected = connected,
                                connectedDeviceName = if (connected) name else it.connectedDeviceName,
                                connectedDeviceAddress = if (connected) device?.address else it.connectedDeviceAddress,
                            )
                        }
                        PodVoiceRuntimeBus.log(
                            "HFP",
                            if (connected) "Профиль HFP подключён: $name" else "Профиль HFP отключён: $name",
                            if (connected) EventSeverity.SUCCESS else EventSeverity.INFO,
                        )
                        updateOngoingNotification()
                    }
                }

                BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED -> {
                    val state = intent.getIntExtra(BluetoothProfile.EXTRA_STATE, BluetoothProfile.STATE_DISCONNECTED)
                    val connected = state == BluetoothProfile.STATE_CONNECTED
                    if (matchesSelectedOrAirPods(device)) {
                        val name = safeDeviceName(device)
                        PodVoiceRuntimeBus.updateState {
                            it.copy(
                                a2dpConnected = connected,
                                connectedDeviceName = if (connected) name else if (!it.hfpConnected) null else it.connectedDeviceName,
                                connectedDeviceAddress = if (connected) device?.address else if (!it.hfpConnected) null else it.connectedDeviceAddress,
                            )
                        }
                        PodVoiceRuntimeBus.log(
                            "A2DP",
                            if (connected) "Аудио A2DP подключено: $name" else "Аудио A2DP отключено: $name",
                            EventSeverity.INFO,
                        )
                        updateOngoingNotification()
                    }
                }

                BluetoothHeadset.ACTION_AUDIO_STATE_CHANGED -> {
                    val state = intent.getIntExtra(BluetoothProfile.EXTRA_STATE, BluetoothHeadset.STATE_AUDIO_DISCONNECTED)
                    val scoActive = state == BluetoothHeadset.STATE_AUDIO_CONNECTING ||
                        state == BluetoothHeadset.STATE_AUDIO_CONNECTED
                    PodVoiceRuntimeBus.updateState { it.copy(scoAudioActive = scoActive) }

                    val stateLabel = when (state) {
                        BluetoothHeadset.STATE_AUDIO_CONNECTING -> "CONNECTING"
                        BluetoothHeadset.STATE_AUDIO_CONNECTED -> "CONNECTED"
                        else -> "DISCONNECTED"
                    }
                    PodVoiceRuntimeBus.log("HFP-SCO", "Состояние SCO (${safeDeviceName(device)}): $stateLabel", EventSeverity.INFO)

                    if (state == BluetoothHeadset.STATE_AUDIO_CONNECTED &&
                        currentSettings.scoMonitorEnabled &&
                        matchesSelectedOrAirPods(device) &&
                        !isPhoneCallActive() &&
                        !isRecentSelfScoRequest()
                    ) {
                        PodVoiceRuntimeBus.log(
                            "HFP-SCO",
                            "Обнаружен голосовой запрос от ${safeDeviceName(device)}",
                            EventSeverity.TRIGGER,
                        )
                        serviceScope.launch {
                            AssistantLauncher.triggerFromBackground(
                                context = applicationContext,
                                settings = currentSettings,
                                source = "AirPods HFP SCO",
                                onStartHfpVoiceRecognition = ::startBluetoothVoiceRecognition,
                            )
                        }
                    }
                }

                AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED -> {
                    val scoState = intent.getIntExtra(AudioManager.EXTRA_SCO_AUDIO_STATE, AudioManager.SCO_AUDIO_STATE_DISCONNECTED)
                    if (scoState == AudioManager.SCO_AUDIO_STATE_CONNECTED &&
                        currentSettings.scoMonitorEnabled &&
                        PodVoiceRuntimeBus.runtimeState.value.connectedDeviceName != null &&
                        !isPhoneCallActive() &&
                        !isRecentSelfScoRequest()
                    ) {
                        PodVoiceRuntimeBus.log(
                            "SCO",
                            "Системный SCO-канал открыт наушниками",
                            EventSeverity.TRIGGER,
                        )
                        serviceScope.launch {
                            AssistantLauncher.triggerFromBackground(
                                context = applicationContext,
                                settings = currentSettings,
                                source = "Samsung Bluetooth SCO",
                                onStartHfpVoiceRecognition = ::startBluetoothVoiceRecognition,
                            )
                        }
                    }
                }

                ACTION_BATTERY_LEVEL_CHANGED -> {
                    if (matchesSelectedOrAirPods(device)) {
                        val level = intent.getIntExtra(EXTRA_BATTERY_LEVEL, -1)
                        if (level in 0..100) {
                            PodVoiceRuntimeBus.updateState { it.copy(overallBatteryPercent = level) }
                            PodVoiceRuntimeBus.log("BAT", "Заряд ${safeDeviceName(device)} (HFP): $level%", EventSeverity.INFO)
                        }
                    }
                }

                BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                    if (matchesSelectedOrAirPods(device)) {
                        PodVoiceRuntimeBus.updateState {
                            it.copy(
                                hfpConnected = false,
                                a2dpConnected = false,
                                scoAudioActive = false,
                                connectedDeviceName = null,
                                connectedDeviceAddress = null,
                                overallBatteryPercent = null,
                            )
                        }
                        PodVoiceRuntimeBus.log("BT", "Отключено устройство: ${safeDeviceName(device)}", EventSeverity.INFO)
                        updateOngoingNotification()
                    }
                }
            }
        }
    }

    // Separate receiver/filter ONLY for Apple Vendor-Specific AT commands (category .76)
    private val appleVendorReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != BluetoothHeadset.ACTION_VENDOR_SPECIFIC_HEADSET_EVENT) return
            val cmd = intent.getStringExtra(BluetoothHeadset.EXTRA_VENDOR_SPECIFIC_HEADSET_EVENT_CMD)
            if (!cmd.isNullOrBlank()) {
                PodVoiceRuntimeBus.log("APPLE-AT", "Команда гарнитуры: $cmd", EventSeverity.INFO)
                if (cmd.contains("IPHONEACCEV", ignoreCase = true)) {
                    @Suppress("DEPRECATION")
                    val args = intent.extras?.get(BluetoothHeadset.EXTRA_VENDOR_SPECIFIC_HEADSET_EVENT_ARGS) as? Array<*>
                    val level = AppleBleParser.parseIphoneAccevBattery(args)
                    if (level != null) {
                        PodVoiceRuntimeBus.updateState { it.copy(overallBatteryPercent = level) }
                        PodVoiceRuntimeBus.log("BAT", "Заряд Apple AT (+IPHONEACCEV): $level%", EventSeverity.INFO)
                    }
                }
            }
        }
    }

    private val bleScanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val rssi = result.rssi
            if (rssi < -82) return
            val mfgData = result.scanRecord?.getManufacturerSpecificData(AppleBleParser.APPLE_COMPANY_ID)
            val parsed = AppleBleParser.parseManufacturerData(mfgData) ?: return

            val now = System.currentTimeMillis()
            val stale = now - lastBleTimestampMs > 8_000L
            if (!stale && rssi + 8 < lastBleRssi) {
                return
            }
            lastBleRssi = rssi
            lastBleTimestampMs = now

            val telemetry = parsed.telemetry
            val bestPod = listOfNotNull(telemetry.leftPercent, telemetry.rightPercent).minOrNull()
            PodVoiceRuntimeBus.updateState { state ->
                state.copy(
                    batteryTelemetry = telemetry,
                    overallBatteryPercent = bestPod ?: state.overallBatteryPercent,
                )
            }

            if (lastLoggedBleModelHex != parsed.modelIdHex) {
                lastLoggedBleModelHex = parsed.modelIdHex
                PodVoiceRuntimeBus.log(
                    "BLE",
                    "Получен заряд ${telemetry.modelName} (${parsed.modelIdHex}, ${rssi} dBm): " +
                        "Л=${telemetry.leftPercent ?: "-"}% П=${telemetry.rightPercent ?: "-"}% Кейс=${telemetry.casePercent ?: "-"}%",
                    EventSeverity.SUCCESS,
                )
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        settingsRepository = SettingsRepository(applicationContext)
        createNotificationChannel()

        serviceScope.launch {
            settingsRepository.settingsFlow.collectLatest { settings ->
                currentSettings = settings
                syncMediaSession(settings.triplePressTriggerEnabled)
                refreshConnectedDevices()
                updateOngoingNotification()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                serviceScope.launch { settingsRepository.setBridgeEnabled(false) }
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_MANUAL_TRIGGER -> {
                serviceScope.launch {
                    AssistantLauncher.triggerFromBackground(
                        context = applicationContext,
                        settings = currentSettings,
                        source = "Уведомление PodVoice",
                        onStartHfpVoiceRecognition = ::startBluetoothVoiceRecognition,
                    )
                }
                return START_STICKY
            }
        }

        if (!BluetoothDeviceInspector.hasBluetoothConnectPermission(this)) {
            PodVoiceRuntimeBus.log(
                "SERVICE",
                "Остановка: требуется разрешение BLUETOOTH_CONNECT",
                EventSeverity.ERROR,
            )
            stopSelf()
            return START_NOT_STICKY
        }

        try {
            val notification = buildNotification()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (e: SecurityException) {
            PodVoiceRuntimeBus.log("SERVICE", "Нет прав для Foreground Service: ${e.message}", EventSeverity.ERROR)
            stopSelf()
            return START_NOT_STICKY
        }

        registerBluetoothReceivers()
        registerPlaybackObserver()
        attachHeadsetProxy()
        refreshConnectedDevices()
        startBleTelemetryScan()
        syncMediaSession(currentSettings.triplePressTriggerEnabled)
        if (currentSettings.triplePressTriggerEnabled &&
            currentSettings.interceptDuringMusicEnabled &&
            isThirdPartyMusicPlaying()
        ) {
            scheduleMediaButtonPriorityClaim()
        }

        PodVoiceRuntimeBus.updateState {
            it.copy(
                serviceRunning = true,
                bluetoothEnabled = BluetoothDeviceInspector.isBluetoothEnabled(this),
            )
        }
        PodVoiceRuntimeBus.log("SERVICE", "Фоновый мост PodVoice запущен (connectedDevice)", EventSeverity.SUCCESS)
        return START_STICKY
    }

    override fun onDestroy() {
        claimPriorityJob?.cancel()
        forwardRestoreJob?.cancel()
        unregisterPlaybackObserver()
        stopBleTelemetryScan()
        releaseMediaSession()
        detachHeadsetProxy()
        unregisterBluetoothReceivers()
        PodVoiceRuntimeBus.updateState { it.copy(serviceRunning = false) }
        PodVoiceRuntimeBus.log("SERVICE", "Фоновый мост PodVoice остановлен", EventSeverity.INFO)
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun attachHeadsetProxy() {
        if (headsetProxy != null) return
        val adapter = BluetoothDeviceInspector.getAdapter(this) ?: return
        try {
            adapter.getProfileProxy(this, headsetProxyListener, BluetoothProfile.HEADSET)
        } catch (_: Exception) {
            // ignore
        }
    }

    private fun detachHeadsetProxy() {
        val proxy = headsetProxy ?: return
        try {
            BluetoothDeviceInspector.getAdapter(this)?.closeProfileProxy(BluetoothProfile.HEADSET, proxy)
        } catch (_: Exception) {
            // ignore
        }
        headsetProxy = null
    }

    private fun registerBluetoothReceivers() {
        if (receiversRegistered) return

        // Filter 1: Standard Bluetooth & SCO broadcasts (MUST NOT have a vendor category!)
        val standardFilter = IntentFilter().apply {
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED)
            addAction(BluetoothHeadset.ACTION_AUDIO_STATE_CHANGED)
            addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(ACTION_BATTERY_LEVEL_CHANGED)
            addAction(AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED)
        }
        ContextCompat.registerReceiver(
            this,
            bluetoothEventReceiver,
            standardFilter,
            ContextCompat.RECEIVER_EXPORTED,
        )

        // Filter 2: Apple Vendor-Specific Headset AT Events (Company ID 76 / 0x004C)
        val appleVendorFilter = IntentFilter().apply {
            addAction(BluetoothHeadset.ACTION_VENDOR_SPECIFIC_HEADSET_EVENT)
            addCategory(BluetoothHeadset.VENDOR_SPECIFIC_HEADSET_EVENT_COMPANY_ID_CATEGORY + ".76")
        }
        ContextCompat.registerReceiver(
            this,
            appleVendorReceiver,
            appleVendorFilter,
            ContextCompat.RECEIVER_EXPORTED,
        )

        receiversRegistered = true
    }

    private fun unregisterBluetoothReceivers() {
        if (!receiversRegistered) return
        try {
            unregisterReceiver(bluetoothEventReceiver)
        } catch (_: IllegalArgumentException) {
            // already unregistered
        }
        try {
            unregisterReceiver(appleVendorReceiver)
        } catch (_: IllegalArgumentException) {
            // already unregistered
        }
        receiversRegistered = false
    }

    private fun registerPlaybackObserver() {
        if (playbackCallbackRegistered || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val cb = audioPlaybackCallback ?: return
        val am = getSystemService(AudioManager::class.java) ?: return
        try {
            am.registerAudioPlaybackCallback(cb, Handler(Looper.getMainLooper()))
            playbackCallbackRegistered = true
        } catch (_: Exception) {
            // ignore
        }
    }

    private fun unregisterPlaybackObserver() {
        if (!playbackCallbackRegistered || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val cb = audioPlaybackCallback ?: return
        val am = getSystemService(AudioManager::class.java) ?: return
        try {
            am.unregisterAudioPlaybackCallback(cb)
        } catch (_: Exception) {
            // ignore
        }
        playbackCallbackRegistered = false
    }

    private fun isThirdPartyMusicPlaying(): Boolean {
        val am = getSystemService(AudioManager::class.java) ?: return false
        return am.isMusicActive
    }

    /**
     * When another player (Spotify, YouTube Music, Yandex Music, etc.) starts playing, Android's
     * MediaSessionStack routes Bluetooth AVRCP keys to that player. Emitting a 120ms silent PCM
     * pulse WITHOUT requesting AudioFocus moves PodVoice to the top of the media button stack
     * while music continues uninterrupted — then Play/Pause & Next are forwarded transparently via
     * AudioManager.dispatchMediaKeyEvent (zero special permissions!) and Triple-Press (PREVIOUS)
     * summons Gemini instead of rewinding the track.
     */
    private fun scheduleMediaButtonPriorityClaim(initialDelayMs: Long = 450L) {
        claimPriorityJob?.cancel()
        claimPriorityJob = serviceScope.launch {
            delay(initialDelayMs)
            if (!currentSettings.triplePressTriggerEnabled || !currentSettings.interceptDuringMusicEnabled) return@launch
            if (isForwardingMediaKey) return@launch
            if (!isThirdPartyMusicPlaying()) return@launch

            syncMediaSession(true)
            setMediaSessionPlaybackState(PlaybackState.STATE_PLAYING)
            isPlayingSilentClaim = true
            lastSilentClaimAtMs = System.currentTimeMillis()
            try {
                withContext(Dispatchers.Default) {
                    emitSilentMediaPriorityPulse()
                }
            } finally {
                lastSilentClaimAtMs = System.currentTimeMillis()
                isPlayingSilentClaim = false
            }

            val now = System.currentTimeMillis()
            if (now - lastLoggedProxyActiveAtMs > 15_000L) {
                lastLoggedProxyActiveAtMs = now
                PodVoiceRuntimeBus.log(
                    "MEDIA-PROXY",
                    "Перехват тройного нажатия активен поверх воспроизведения музыки",
                    EventSeverity.SUCCESS,
                )
            }
        }
    }

    /**
     * Temporarily steps PodVoice's MediaSession aside so Play/Pause and Next Track events
     * pass directly to the underlying music player via AudioManager.dispatchMediaKeyEvent,
     * then re-claims top priority for Triple-Press once the player processes the key.
     */
    private fun forwardMediaKeyToUnderlyingPlayer(keyCode: Int) {
        val am = getSystemService(AudioManager::class.java) ?: return
        isForwardingMediaKey = true
        claimPriorityJob?.cancel()
        forwardRestoreJob?.cancel()

        mediaSession?.isActive = false

        val eventTime = android.os.SystemClock.uptimeMillis()
        try {
            am.dispatchMediaKeyEvent(KeyEvent(eventTime, eventTime, KeyEvent.ACTION_DOWN, keyCode, 0))
            am.dispatchMediaKeyEvent(KeyEvent(eventTime, eventTime, KeyEvent.ACTION_UP, keyCode, 0))
            PodVoiceRuntimeBus.log(
                "MEDIA-PROXY",
                "Передано в плеер: ${KeyEvent.keyCodeToString(keyCode)}",
                EventSeverity.INFO,
            )
        } catch (_: Exception) {
            // ignore
        }

        forwardRestoreJob = serviceScope.launch {
            delay(380L)
            isForwardingMediaKey = false
            if (currentSettings.triplePressTriggerEnabled) {
                syncMediaSession(true)
                if (currentSettings.interceptDuringMusicEnabled && isThirdPartyMusicPlaying()) {
                    scheduleMediaButtonPriorityClaim(initialDelayMs = 250L)
                } else {
                    setMediaSessionPlaybackState(PlaybackState.STATE_PAUSED)
                }
            }
        }
    }

    private fun emitSilentMediaPriorityPulse() {
        val sampleRate = 48000
        val durationMs = 120
        val pcm = ShortArray((sampleRate * durationMs) / 1000) // pure digital silence
        var track: AudioTrack? = null
        try {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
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
            Thread.sleep((durationMs + 25).toLong())
        } catch (_: Exception) {
            // Non-fatal
        } finally {
            try {
                track?.stop()
                track?.release()
            } catch (_: Exception) {
                // ignore
            }
        }
    }

    private fun setMediaSessionPlaybackState(state: Int) {
        val session = mediaSession ?: return
        val playbackState = PlaybackState.Builder()
            .setActions(
                PlaybackState.ACTION_PLAY_PAUSE or
                    PlaybackState.ACTION_PLAY or
                    PlaybackState.ACTION_PAUSE or
                    PlaybackState.ACTION_SKIP_TO_PREVIOUS or
                    PlaybackState.ACTION_SKIP_TO_NEXT
            )
            .setState(state, 0L, if (state == PlaybackState.STATE_PLAYING) 1f else 0f)
            .build()
        session.setPlaybackState(playbackState)
        session.isActive = true
    }

    private fun syncMediaSession(enabled: Boolean) {
        if (!enabled) {
            releaseMediaSession()
            return
        }
        if (mediaSession != null) return

        val session = MediaSession(this, "PodVoiceStemSession").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onMediaButtonEvent(mediaButtonIntent: Intent): Boolean {
                    val keyEvent: KeyEvent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        mediaButtonIntent.getParcelableExtra(Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        mediaButtonIntent.getParcelableExtra(Intent.EXTRA_KEY_EVENT)
                    }
                    if (keyEvent == null) return super.onMediaButtonEvent(mediaButtonIntent)
                    return handleHeadsetKeyEvent(keyEvent)
                }
            })
        }
        mediaSession = session
        setMediaSessionPlaybackState(PlaybackState.STATE_PAUSED)
    }

    private fun handleHeadsetKeyEvent(event: KeyEvent): Boolean {
        if (isForwardingMediaKey) return false

        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            PodVoiceRuntimeBus.log(
                "KEY",
                "Нажатие гарнитуры: ${KeyEvent.keyCodeToString(event.keyCode)}",
                EventSeverity.INFO,
            )
        }

        when (event.keyCode) {
            KeyEvent.KEYCODE_VOICE_ASSIST,
            KeyEvent.KEYCODE_ASSIST -> {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    serviceScope.launch {
                        AssistantLauncher.triggerFromBackground(
                            context = applicationContext,
                            settings = currentSettings,
                            source = "Клавиша гарнитуры (${KeyEvent.keyCodeToString(event.keyCode)})",
                            onStartHfpVoiceRecognition = ::startBluetoothVoiceRecognition,
                        )
                    }
                    return true
                }
            }

            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                if (currentSettings.triplePressTriggerEnabled) {
                    if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                        serviceScope.launch {
                            AssistantLauncher.triggerFromBackground(
                                context = applicationContext,
                                settings = currentSettings,
                                source = "Тройное нажатие ножки AirPods 4",
                                onStartHfpVoiceRecognition = ::startBluetoothVoiceRecognition,
                            )
                        }
                    }
                    return true
                }
            }

            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            KeyEvent.KEYCODE_MEDIA_PLAY,
            KeyEvent.KEYCODE_MEDIA_PAUSE,
            KeyEvent.KEYCODE_MEDIA_NEXT -> {
                if (currentSettings.interceptDuringMusicEnabled) {
                    if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                        forwardMediaKeyToUnderlyingPlayer(event.keyCode)
                    }
                    return true
                }
            }
        }
        return false
    }

    @SuppressLint("MissingPermission")
    private fun startBluetoothVoiceRecognition(): Boolean {
        if (!BluetoothDeviceInspector.hasBluetoothConnectPermission(this)) return false
        val proxy = headsetProxy ?: return false
        val connected = try {
            proxy.connectedDevices.orEmpty()
        } catch (_: SecurityException) {
            return false
        }
        val target = connected.firstOrNull { matchesSelectedOrAirPods(it) } ?: connected.firstOrNull()
            ?: return false
        return try {
            proxy.startVoiceRecognition(target)
        } catch (_: Exception) {
            false
        }
    }

    private fun releaseMediaSession() {
        try {
            mediaSession?.isActive = false
            mediaSession?.release()
        } catch (_: Exception) {
            // ignore
        }
        mediaSession = null
    }

    @SuppressLint("MissingPermission")
    private fun startBleTelemetryScan() {
        if (isBleScanning) return
        if (!BluetoothDeviceInspector.hasBluetoothScanPermission(this)) return
        val adapter = BluetoothDeviceInspector.getAdapter(this) ?: return
        if (!adapter.isEnabled) return

        val scanner = adapter.bluetoothLeScanner ?: return
        val filter = ScanFilter.Builder()
            .setManufacturerData(
                AppleBleParser.APPLE_COMPANY_ID,
                byteArrayOf(AppleBleParser.PROXIMITY_PAIRING_TYPE),
                byteArrayOf(0xFF.toByte()),
            )
            .build()
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_BALANCED)
            .build()

        try {
            scanner.startScan(listOf(filter), settings, bleScanCallback)
            bleScanner = scanner
            isBleScanning = true
            PodVoiceRuntimeBus.log("BLE", "Сканирование телеметрии Apple (0x004C / 0x07) активно", EventSeverity.INFO)
        } catch (e: Exception) {
            PodVoiceRuntimeBus.log("BLE", "BLE-телеметрия недоступна: ${e.message}", EventSeverity.WARNING)
        }
    }

    @SuppressLint("MissingPermission")
    private fun stopBleTelemetryScan() {
        if (!isBleScanning) return
        try {
            bleScanner?.stopScan(bleScanCallback)
        } catch (_: Exception) {
            // ignore
        }
        isBleScanning = false
    }

    private fun refreshConnectedDevices() {
        val devices = BluetoothDeviceInspector.getPairedAudioDevices(this)
        val selectedAddress = currentSettings.selectedDeviceAddress
        val match = if (selectedAddress.isNotBlank()) {
            devices.firstOrNull { it.address.equals(selectedAddress, ignoreCase = true) }
        } else {
            devices.firstOrNull { it.isConnected && it.isLikelyAirPods }
                ?: devices.firstOrNull { it.isConnected }
        }

        val isConnected = match?.isConnected == true
        PodVoiceRuntimeBus.updateState {
            it.copy(
                bluetoothEnabled = BluetoothDeviceInspector.isBluetoothEnabled(this),
                connectedDeviceName = if (isConnected) match?.name else null,
                connectedDeviceAddress = if (isConnected) match?.address else null,
                hfpConnected = isConnected,
                a2dpConnected = isConnected,
            )
        }
    }

    @SuppressLint("MissingPermission")
    private fun matchesSelectedOrAirPods(device: BluetoothDevice?): Boolean {
        if (device == null) return true
        val selected = currentSettings.selectedDeviceAddress
        if (selected.isNotBlank()) {
            return device.address.equals(selected, ignoreCase = true)
        }
        return BluetoothDeviceInspector.isLikelyAirPods(device)
    }

    @SuppressLint("MissingPermission")
    private fun safeDeviceName(device: BluetoothDevice?): String {
        if (device == null) return "AirPods"
        return try {
            device.name?.takeIf { it.isNotBlank() } ?: device.address
        } catch (_: SecurityException) {
            device.address
        }
    }

    private fun isRecentSelfScoRequest(): Boolean {
        val now = System.currentTimeMillis()
        val scoDelta = now - AssistantLauncher.lastSelfScoRequestAtMs
        val launchDelta = now - AssistantLauncher.lastAssistantLaunchAtMs
        return scoDelta in 0..SELF_SCO_IGNORE_WINDOW_MS ||
            launchDelta in 0..SELF_SCO_IGNORE_WINDOW_MS
    }

    private fun isPhoneCallActive(): Boolean {
        val am = getSystemService(AudioManager::class.java) ?: return false
        return am.mode == AudioManager.MODE_IN_CALL ||
            am.mode == AudioManager.MODE_IN_COMMUNICATION ||
            am.mode == AudioManager.MODE_RINGTONE
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                NOTIFICATION_CHANNEL_ID,
                getString(R.string.notif_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.notif_channel_desc)
                setShowBadge(false)
            }
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
        }
    }

    private fun updateOngoingNotification() {
        if (!PodVoiceRuntimeBus.runtimeState.value.serviceRunning) return
        val nm = getSystemService(NotificationManager::class.java) ?: return
        nm.notify(NOTIFICATION_ID, buildNotification())
    }

    private fun buildNotification(): Notification {
        val state = PodVoiceRuntimeBus.runtimeState.value
        val title = if (state.connectedDeviceName != null) {
            getString(R.string.notif_title_connected, state.connectedDeviceName)
        } else {
            getString(R.string.notif_title_waiting)
        }

        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val triggerIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, AirPodsBridgeService::class.java).setAction(ACTION_MANUAL_TRIGGER),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val stopIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, AirPodsBridgeService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tile_podvoice)
            .setContentTitle(title)
            .setContentText(getString(R.string.notif_text_ready))
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openAppIntent)
            .addAction(0, getString(R.string.notif_action_trigger), triggerIntent)
            .addAction(0, getString(R.string.notif_action_stop), stopIntent)
            .build()
    }
}
