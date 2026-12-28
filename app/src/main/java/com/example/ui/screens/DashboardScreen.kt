package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.BluetoothConnected
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.data.AirPodsBatteryTelemetry
import com.example.data.TargetAssistantType
import com.example.ui.PodVoiceUiState
import com.example.ui.theme.LiveMint
import com.example.ui.theme.ObsidianBackground
import com.example.ui.theme.SpatialCyan
import com.example.ui.theme.TextPrimaryDark
import com.example.ui.theme.TextSecondaryDark
import com.example.ui.theme.VoiceIris

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DashboardScreen(
    uiState: PodVoiceUiState,
    onToggleBridge: (Boolean) -> Unit,
    onTestTrigger: () -> Unit,
    onOpenDevicePicker: () -> Unit,
    onRequestPermissions: () -> Unit,
    onLinkCompanion: () -> Unit,
    onOpenNotificationAccess: () -> Unit,
    onNavigateToGestures: () -> Unit,
    onNavigateToSetup: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val runtime = uiState.runtime
    val settings = uiState.settings
    val env = uiState.env
    val hasPermissions = env.hasBluetoothConnect && env.hasBluetoothScan

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // Brand Header
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Text(
                        text = stringResource(R.string.hero_subtitle_airpods),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }

                StatusPill(
                    text = when {
                        !hasPermissions -> stringResource(R.string.status_permission_needed)
                        !env.isBluetoothEnabled -> stringResource(R.string.status_bluetooth_off)
                        runtime.connectedDeviceName != null -> stringResource(R.string.status_connected)
                        runtime.serviceRunning -> stringResource(R.string.status_bridge_listening)
                        else -> stringResource(R.string.status_waiting_device)
                    },
                    isLive = runtime.connectedDeviceName != null || runtime.serviceRunning,
                    isWarning = !hasPermissions || !env.isBluetoothEnabled,
                )
            }
        }

        // Permission callout if Bluetooth permission is missing
        item {
            AnimatedVisibility(visible = !hasPermissions) {
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.72f),
                    ),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Security,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.size(24.dp),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.step_bt_perm_title),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                            Text(
                                text = stringResource(R.string.step_bt_perm_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.85f),
                            )
                        }
                        FilledTonalButton(
                            onClick = onRequestPermissions,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("dashboard_grant_permissions_button"),
                        ) {
                            Text(stringResource(R.string.btn_configure))
                        }
                    }
                }
            }
        }

        // CompanionDeviceManager background-launch exemption banner for Samsung S22 (Android 14+)
        item {
            AnimatedVisibility(visible = hasPermissions && !env.hasCompanionAssociation) {
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
                    ),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.5f)),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.LockOpen,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(24.dp),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.step_companion_title),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = stringResource(R.string.step_companion_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        FilledTonalButton(
                            onClick = onLinkCompanion,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("dashboard_link_companion_button"),
                        ) {
                            Text(stringResource(R.string.btn_link_companion))
                        }
                    }
                }
            }
        }

        // NotificationListener access callout for triple-press interception during music playback
        item {
            AnimatedVisibility(
                visible = hasPermissions && env.hasCompanionAssociation && !env.hasNotificationListenerAccess,
            ) {
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.48f),
                    ),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f)),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.NotificationsActive,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(24.dp),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.step_media_proxy_title),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = stringResource(R.string.step_media_proxy_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        FilledTonalButton(
                            onClick = onOpenNotificationAccess,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("dashboard_enable_media_proxy_button"),
                        ) {
                            Text(stringResource(R.string.btn_enable))
                        }
                    }
                }
            }
        }

        // Hero AirPods 4 Showcase + Live BLE Telemetry Card
        item {
            AirPodsHeroCard(
                deviceName = runtime.connectedDeviceName
                    ?: settings.selectedDeviceName.takeIf { it.isNotBlank() }
                    ?: stringResource(R.string.device_auto_detect),
                isConnected = runtime.connectedDeviceName != null,
                isBridgeActive = runtime.serviceRunning,
                telemetry = runtime.batteryTelemetry,
                overallBatteryPercent = runtime.overallBatteryPercent,
                onSelectDevice = onOpenDevicePicker,
            )
        }

        // Master Bridge Control Card with live animated acoustic waves
        item {
            MasterBridgeCard(
                isRunning = runtime.serviceRunning,
                hasPermissions = hasPermissions,
                onToggle = { enabled ->
                    if (!hasPermissions) {
                        onRequestPermissions()
                    } else {
                        onToggleBridge(enabled)
                    }
                },
            )
        }

        // Quick Actions Row
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Button(
                    onClick = onTestTrigger,
                    shape = MaterialTheme.shapes.medium,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 52.dp)
                        .testTag("test_assistant_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.GraphicEq,
                        contentDescription = stringResource(R.string.cd_test_trigger),
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.action_test_assistant),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                OutlinedButton(
                    onClick = onOpenDevicePicker,
                    shape = MaterialTheme.shapes.medium,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 52.dp)
                        .testTag("select_device_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Headphones,
                        contentDescription = stringResource(R.string.cd_select_device),
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.action_select_device),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        // Active Stem-Hold Pipeline Summary
        item {
            val assistantName = when (settings.targetAssistant) {
                TargetAssistantType.GOOGLE_GEMINI -> stringResource(R.string.assistant_google)
                TargetAssistantType.GEMINI_APP -> stringResource(R.string.assistant_gemini_app)
                TargetAssistantType.SAMSUNG_BIXBY -> stringResource(R.string.assistant_bixby)
                TargetAssistantType.SYSTEM_DEFAULT -> stringResource(R.string.assistant_default_system)
                TargetAssistantType.CUSTOM_PACKAGE -> settings.customAssistantLabel.ifBlank {
                    settings.customAssistantPackage
                }
            }

            Surface(
                onClick = onNavigateToGestures,
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("gesture_summary_card"),
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            modifier = Modifier.size(44.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.TouchApp,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.summary_gesture_title),
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                text = assistantName,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SummaryBadge(
                            icon = Icons.Rounded.NotificationsActive,
                            label = if (settings.activationChimeEnabled) {
                                stringResource(R.string.summary_chime_on)
                            } else {
                                stringResource(R.string.summary_chime_off)
                            },
                            active = settings.activationChimeEnabled,
                        )
                        SummaryBadge(
                            icon = Icons.Rounded.Mic,
                            label = if (settings.routeBluetoothScoMic) {
                                stringResource(R.string.summary_sco_on)
                            } else {
                                stringResource(R.string.summary_sco_off)
                            },
                            active = settings.routeBluetoothScoMic,
                        )
                        SummaryBadge(
                            icon = Icons.Rounded.LockOpen,
                            label = if (settings.wakeLockScreen) {
                                stringResource(R.string.summary_lockscreen_on)
                            } else {
                                stringResource(R.string.summary_lockscreen_off)
                            },
                            active = settings.wakeLockScreen,
                        )
                    }
                }
            }
        }

        // Samsung S22 One UI Quick Checklist Link
        item {
            Surface(
                onClick = onNavigateToSetup,
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("samsung_setup_shortcut_card"),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Bolt,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.size(22.dp),
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.setup_header_title),
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            text = stringResource(R.string.step_battery_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        item { Spacer(modifier = Modifier.height(12.dp)) }
    }
}

@Composable
private fun AirPodsHeroCard(
    deviceName: String,
    isConnected: Boolean,
    isBridgeActive: Boolean,
    telemetry: AirPodsBatteryTelemetry?,
    overallBatteryPercent: Int?,
    onSelectDevice: () -> Unit,
) {
    val previewPainter = if (LocalInspectionMode.current) {
        painterResource(R.drawable.img_airpods_hero_1798422444076)
    } else {
        null
    }

    Card(
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = ObsidianBackground),
        border = BorderStroke(
            width = 1.dp,
            color = if (isConnected) SpatialCyan.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outlineVariant,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f),
            ) {
                AsyncImage(
                    model = R.drawable.img_airpods_hero_1798422444076,
                    contentDescription = stringResource(R.string.cd_hero_airpods),
                    placeholder = previewPainter,
                    error = previewPainter,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )

                // Directional obsidian scrim so text on left stays razor-legible
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.horizontalGradient(
                                0.0f to ObsidianBackground.copy(alpha = 0.94f),
                                0.48f to ObsidianBackground.copy(alpha = 0.68f),
                                0.78f to Color.Transparent,
                            )
                        )
                )

                Column(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .fillMaxWidth(0.58f)
                        .padding(horizontal = 20.dp, vertical = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = if (isConnected) {
                                Icons.Rounded.BluetoothConnected
                            } else {
                                Icons.Rounded.Bluetooth
                            },
                            contentDescription = stringResource(R.string.cd_bluetooth_status),
                            tint = if (isConnected) LiveMint else SpatialCyan,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = telemetry?.modelName ?: "Apple AirPods 4",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (isConnected) LiveMint else SpatialCyan,
                        )
                    }

                    Text(
                        text = deviceName,
                        style = MaterialTheme.typography.headlineSmall,
                        color = TextPrimaryDark,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )

                    Text(
                        text = if (isBridgeActive) {
                            stringResource(R.string.summary_gesture_subtitle)
                        } else {
                            stringResource(R.string.bridge_desc_inactive)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondaryDark,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // Live BLE & HFP Battery Telemetry Strip
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        BatteryTile(
                            label = stringResource(R.string.battery_left),
                            percent = telemetry?.leftPercent ?: overallBatteryPercent,
                            charging = telemetry?.leftCharging == true,
                            inEar = telemetry?.leftInEar == true,
                            modifier = Modifier.weight(1f),
                        )
                        BatteryTile(
                            label = stringResource(R.string.battery_right),
                            percent = telemetry?.rightPercent ?: overallBatteryPercent,
                            charging = telemetry?.rightCharging == true,
                            inEar = telemetry?.rightInEar == true,
                            modifier = Modifier.weight(1f),
                        )
                        BatteryTile(
                            label = stringResource(R.string.battery_case),
                            percent = telemetry?.casePercent,
                            charging = telemetry?.caseCharging == true,
                            inEar = false,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (telemetry == null) {
                        Text(
                            text = if (overallBatteryPercent != null) {
                                stringResource(R.string.ble_hfp_fallback_hint, overallBatteryPercent)
                            } else {
                                stringResource(R.string.ble_telemetry_hint)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BatteryTile(
    label: String,
    percent: Int?,
    charging: Boolean,
    inEar: Boolean,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = if (percent != null) "$percent%" else stringResource(R.string.battery_unavailable),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = when {
                        percent == null -> MaterialTheme.colorScheme.onSurfaceVariant
                        percent <= 20 -> MaterialTheme.colorScheme.error
                        else -> MaterialTheme.colorScheme.onSurface
                    },
                )
                if (charging) {
                    Icon(
                        imageVector = Icons.Rounded.BatteryChargingFull,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.size(15.dp),
                    )
                }
            }
            if (inEar) {
                Text(
                    text = stringResource(R.string.in_ear_label),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

@Composable
private fun MasterBridgeCard(
    isRunning: Boolean,
    hasPermissions: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    val infiniteTransition = rememberInfiniteTransition(label = "acoustic_pulse")
    val pulseRadius by infiniteTransition.animateFloat(
        initialValue = 0.25f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "pulse_radius",
    )

    val primaryColor = MaterialTheme.colorScheme.primary
    val secondaryColor = MaterialTheme.colorScheme.secondary

    Surface(
        shape = MaterialTheme.shapes.large,
        color = if (isRunning) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.42f)
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        border = BorderStroke(
            width = 1.2.dp,
            color = if (isRunning) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
            } else {
                MaterialTheme.colorScheme.outlineVariant
            },
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .drawBehind {
                if (isRunning) {
                    val center = Offset(x = 46.dp.toPx(), y = size.height / 2f)
                    val maxR = size.height * 0.9f
                    val alpha = (1f - pulseRadius) * 0.35f
                    drawCircle(
                        color = primaryColor.copy(alpha = alpha),
                        radius = maxR * pulseRadius,
                        center = center,
                        style = Stroke(width = 2.dp.toPx()),
                    )
                    val secondaryPhase = (pulseRadius + 0.5f) % 1f
                    drawCircle(
                        color = secondaryColor.copy(alpha = (1f - secondaryPhase) * 0.28f),
                        radius = maxR * secondaryPhase,
                        center = center,
                        style = Stroke(width = 1.5.dp.toPx()),
                    )
                }
            },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                shape = CircleShape,
                color = if (isRunning) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                },
                modifier = Modifier.size(48.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (isRunning) Icons.Rounded.GraphicEq else Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = if (isRunning) {
                            MaterialTheme.colorScheme.onPrimary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(24.dp),
                    )
                }
            }

            Spacer(modifier = Modifier.width(14.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.bridge_title),
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = if (isRunning) {
                        stringResource(R.string.bridge_desc_active)
                    } else {
                        stringResource(R.string.bridge_desc_inactive)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Spacer(modifier = Modifier.width(10.dp))

            Switch(
                checked = isRunning,
                onCheckedChange = onToggle,
                enabled = hasPermissions || !isRunning,
                modifier = Modifier.testTag("master_bridge_switch"),
            )
        }
    }
}

@Composable
private fun StatusPill(
    text: String,
    isLive: Boolean,
    isWarning: Boolean,
) {
    val bgColor = when {
        isWarning -> MaterialTheme.colorScheme.errorContainer
        isLive -> MaterialTheme.colorScheme.tertiaryContainer
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val fgColor = when {
        isWarning -> MaterialTheme.colorScheme.onErrorContainer
        isLive -> MaterialTheme.colorScheme.onTertiaryContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        shape = RoundedCornerShape(50),
        color = bgColor,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(
                        when {
                            isWarning -> MaterialTheme.colorScheme.error
                            isLive -> LiveMint
                            else -> VoiceIris
                        }
                    )
            )
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium,
                color = fgColor,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun SummaryBadge(
    icon: ImageVector,
    label: String,
    active: Boolean,
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (active) {
            MaterialTheme.colorScheme.surfaceContainerHigh
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (active) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = if (active) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
    }
}
