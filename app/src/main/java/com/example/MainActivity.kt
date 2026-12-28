package com.example

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.PodVoiceTab
import com.example.ui.PodVoiceViewModel
import com.example.ui.components.DevicePickerDialog
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.GesturesScreen
import com.example.ui.screens.SetupDiagnosticsScreen
import com.example.ui.theme.MyApplicationTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MyApplicationTheme {
                PodVoiceApp()
            }
        }
    }
}

@Composable
fun PodVoiceApp(viewModel: PodVoiceViewModel = viewModel()) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val snackbarHostState = remember { SnackbarHostState() }

    var currentTab by rememberSaveable { mutableStateOf(PodVoiceTab.DASHBOARD) }
    var showDevicePicker by rememberSaveable { mutableStateOf(false) }

    // Return to Dashboard when pressing back on secondary tabs
    BackHandler(enabled = currentTab != PodVoiceTab.DASHBOARD) {
        currentTab = PodVoiceTab.DASHBOARD
    }

    // Refresh Bluetooth state & permissions whenever returning from Android/Samsung Settings
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshEnvironment()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Show transient status messages via Snackbar
    val statusMsg = uiState.env.statusMessage
    LaunchedEffect(statusMsg) {
        if (!statusMsg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(statusMsg)
            viewModel.consumeStatusMessage()
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        viewModel.refreshEnvironment()
    }

    val companionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult(),
    ) {
        viewModel.refreshEnvironment()
    }

    val requestCompanionLink: () -> Unit = {
        viewModel.requestCompanionAssociation { intentSender ->
            companionLauncher.launch(IntentSenderRequest.Builder(intentSender).build())
        }
    }

    val requestRuntimePermissions: () -> Unit = {
        val perms = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(Manifest.permission.BLUETOOTH_CONNECT)
                add(Manifest.permission.BLUETOOTH_SCAN)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        if (perms.isNotEmpty()) {
            permissionLauncher.launch(perms.toTypedArray())
        } else {
            viewModel.refreshEnvironment()
        }
    }

    val copiedToastText = stringResource(R.string.diag_copied)
    val copyLogsToClipboard: () -> Unit = {
        val cm = context.getSystemService(ClipboardManager::class.java)
        val text = viewModel.formatLogs()
        if (text.isNotBlank()) {
            cm?.setPrimaryClip(ClipData.newPlainText("PodVoice Logs", text))
            viewModel.showMessage(copiedToastText)
        }
    }

    val navItems = listOf(
        Triple(
            PodVoiceTab.DASHBOARD,
            stringResource(R.string.nav_dashboard),
            Pair(Icons.Rounded.Dashboard, Icons.Outlined.Dashboard),
        ),
        Triple(
            PodVoiceTab.GESTURES,
            stringResource(R.string.nav_gestures),
            Pair(Icons.Rounded.TouchApp, Icons.Outlined.TouchApp),
        ),
        Triple(
            PodVoiceTab.SETUP,
            stringResource(R.string.nav_setup),
            Pair(Icons.Rounded.Smartphone, Icons.Outlined.Smartphone),
        ),
    )

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavigationRail = maxWidth >= 600.dp

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            bottomBar = {
                if (!useNavigationRail) {
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                        navItems.forEach { (tab, label, icons) ->
                            val selected = currentTab == tab
                            NavigationBarItem(
                                selected = selected,
                                onClick = { currentTab = tab },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) icons.first else icons.second,
                                        contentDescription = label,
                                    )
                                },
                                label = { Text(label) },
                                modifier = Modifier.testTag("nav_${tab.name.lowercase()}"),
                            )
                        }
                    }
                }
            },
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                if (useNavigationRail) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxHeight(),
                    ) {
                        navItems.forEach { (tab, label, icons) ->
                            val selected = currentTab == tab
                            NavigationRailItem(
                                selected = selected,
                                onClick = { currentTab = tab },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) icons.first else icons.second,
                                        contentDescription = label,
                                    )
                                },
                                label = { Text(label) },
                                modifier = Modifier.testTag("rail_${tab.name.lowercase()}"),
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    val contentModifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = 760.dp)

                    when (currentTab) {
                        PodVoiceTab.DASHBOARD -> DashboardScreen(
                            uiState = uiState,
                            onToggleBridge = viewModel::toggleBridge,
                            onTestTrigger = { viewModel.testAssistantTrigger(context) },
                            onOpenDevicePicker = {
                                viewModel.refreshEnvironment()
                                showDevicePicker = true
                            },
                            onRequestPermissions = requestRuntimePermissions,
                            onLinkCompanion = requestCompanionLink,
                            onNavigateToGestures = { currentTab = PodVoiceTab.GESTURES },
                            onNavigateToSetup = { currentTab = PodVoiceTab.SETUP },
                            modifier = contentModifier,
                        )

                        PodVoiceTab.GESTURES -> GesturesScreen(
                            uiState = uiState,
                            onSelectAssistant = viewModel::selectAssistant,
                            onToggleScoMonitor = viewModel::setScoMonitorEnabled,
                            onToggleMediaFallback = viewModel::setMediaButtonFallbackEnabled,
                            onToggleTriplePress = viewModel::setTriplePressTriggerEnabled,
                            onToggleChime = viewModel::setActivationChimeEnabled,
                            onToggleHaptic = viewModel::setHapticFeedbackEnabled,
                            onToggleRouteSco = viewModel::setRouteBluetoothScoMic,
                            onToggleWakeScreen = viewModel::setWakeLockScreen,
                            onChangeTriggerDelay = viewModel::setTriggerDelayMs,
                            onChangeStemActions = viewModel::setStemActions,
                            onApplyAapConfig = viewModel::applyAapStemConfig,
                            onOpenVoiceSettings = viewModel::openVoiceAssistantSettings,
                            modifier = contentModifier,
                        )

                        PodVoiceTab.SETUP -> SetupDiagnosticsScreen(
                            uiState = uiState,
                            onRequestPermissions = requestRuntimePermissions,
                            onOpenDevicePicker = {
                                viewModel.refreshEnvironment()
                                showDevicePicker = true
                            },
                            onLinkCompanion = requestCompanionLink,
                            onOpenVoiceSettings = viewModel::openVoiceAssistantSettings,
                            onOpenBatterySettings = viewModel::openAppDetailsForBattery,
                            onCopyLogs = copyLogsToClipboard,
                            onClearLogs = viewModel::clearLogs,
                            modifier = contentModifier,
                        )
                    }
                }
            }
        }
    }

    if (showDevicePicker) {
        DevicePickerDialog(
            devices = uiState.env.pairedDevices,
            selectedAddress = uiState.settings.selectedDeviceAddress,
            onSelect = viewModel::selectDevice,
            onOpenBluetoothSettings = viewModel::openBluetoothSettings,
            onDismiss = { showDevicePicker = false },
        )
    }
}
