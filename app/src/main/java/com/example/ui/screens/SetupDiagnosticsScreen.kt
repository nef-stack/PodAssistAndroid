package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatterySaver
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.DiagnosticEvent
import com.example.data.EventSeverity
import com.example.ui.PodVoiceUiState
import com.example.ui.theme.MonoFontFamily

@Composable
fun SetupDiagnosticsScreen(
    uiState: PodVoiceUiState,
    onRequestPermissions: () -> Unit,
    onOpenDevicePicker: () -> Unit,
    onLinkCompanion: () -> Unit,
    onOpenNotificationAccess: () -> Unit,
    onOpenVoiceSettings: () -> Unit,
    onOpenBatterySettings: () -> Unit,
    onCopyLogs: () -> Unit,
    onClearLogs: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val env = uiState.env
    val hasBt = env.hasBluetoothConnect && env.hasBluetoothScan
    val hasDevice = uiState.settings.selectedDeviceAddress.isNotBlank() ||
        uiState.runtime.connectedDeviceName != null ||
        env.pairedDevices.any { it.isLikelyAirPods }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = stringResource(R.string.setup_header_title),
                    style = MaterialTheme.typography.headlineSmall,
                )
                Text(
                    text = stringResource(R.string.setup_header_desc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // Step 1: Bluetooth Permissions
        item {
            SetupStepCard(
                icon = Icons.Rounded.Bluetooth,
                title = stringResource(R.string.step_bt_perm_title),
                description = stringResource(R.string.step_bt_perm_desc),
                completed = hasBt,
                actionLabel = if (hasBt) stringResource(R.string.btn_done) else stringResource(R.string.btn_configure),
                onAction = onRequestPermissions,
                testTag = "setup_step_bluetooth",
            )
        }

        // Step 2: Notification Permission
        item {
            SetupStepCard(
                icon = Icons.Rounded.Notifications,
                title = stringResource(R.string.step_notif_perm_title),
                description = stringResource(R.string.step_notif_perm_desc),
                completed = env.hasNotificationPermission,
                actionLabel = if (env.hasNotificationPermission) {
                    stringResource(R.string.btn_done)
                } else {
                    stringResource(R.string.btn_configure)
                },
                onAction = onRequestPermissions,
                testTag = "setup_step_notifications",
            )
        }

        // Step 3: Paired AirPods 4
        item {
            SetupStepCard(
                icon = Icons.Rounded.Headphones,
                title = stringResource(R.string.step_device_pair_title),
                description = stringResource(R.string.step_device_pair_desc),
                completed = hasDevice,
                actionLabel = stringResource(R.string.action_select_device),
                onAction = onOpenDevicePicker,
                testTag = "setup_step_select_airpods",
            )
        }

        // Step 3b: CompanionDeviceManager background-launch association
        item {
            SetupStepCard(
                icon = Icons.Rounded.Bluetooth,
                title = stringResource(R.string.step_companion_title),
                description = stringResource(R.string.step_companion_desc),
                completed = env.hasCompanionAssociation,
                actionLabel = if (env.hasCompanionAssociation) {
                    stringResource(R.string.btn_done)
                } else {
                    stringResource(R.string.btn_link_companion)
                },
                onAction = onLinkCompanion,
                testTag = "setup_step_companion",
            )
        }

        // Step 3c: NotificationListener access for intercepting triple-press during music playback
        item {
            SetupStepCard(
                icon = Icons.Rounded.Notifications,
                title = stringResource(R.string.step_media_proxy_title),
                description = stringResource(R.string.step_media_proxy_desc),
                completed = env.hasNotificationListenerAccess,
                actionLabel = if (env.hasNotificationListenerAccess) {
                    stringResource(R.string.btn_done)
                } else {
                    stringResource(R.string.btn_enable)
                },
                onAction = onOpenNotificationAccess,
                testTag = "setup_step_media_proxy",
            )
        }

        // Step 4: Samsung One UI Default Assistant
        item {
            SetupStepCard(
                icon = Icons.Rounded.RecordVoiceOver,
                title = stringResource(R.string.step_default_assist_title),
                description = stringResource(R.string.step_default_assist_desc),
                completed = false,
                actionLabel = stringResource(R.string.btn_voice_settings),
                onAction = onOpenVoiceSettings,
                testTag = "setup_step_default_assistant",
            )
        }

        // Step 5: Samsung One UI Unrestricted Battery
        item {
            SetupStepCard(
                icon = Icons.Rounded.BatterySaver,
                title = stringResource(R.string.step_battery_title),
                description = stringResource(R.string.step_battery_desc),
                completed = false,
                actionLabel = stringResource(R.string.btn_app_battery),
                onAction = onOpenBatterySettings,
                testTag = "setup_step_battery",
            )
        }

        // AirPods 4 ANC Tip Card
        item {
            Surface(
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f)),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Info,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .size(22.dp),
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = stringResource(R.string.step_anc_tip_title),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = stringResource(R.string.step_anc_tip_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        // Real-Time Signal Diagnostics Console
        item {
            Spacer(modifier = Modifier.height(4.dp))
            DiagnosticsConsoleCard(
                events = uiState.events,
                onCopy = onCopyLogs,
                onClear = onClearLogs,
            )
        }

        item { Spacer(modifier = Modifier.height(12.dp)) }
    }
}

@Composable
private fun SetupStepCard(
    icon: ImageVector,
    title: String,
    description: String,
    completed: Boolean,
    actionLabel: String,
    onAction: () -> Unit,
    testTag: String,
) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            width = 1.dp,
            color = if (completed) {
                MaterialTheme.colorScheme.tertiary.copy(alpha = 0.55f)
            } else {
                MaterialTheme.colorScheme.outlineVariant
            },
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (completed) {
                        MaterialTheme.colorScheme.tertiaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    modifier = Modifier.size(40.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (completed) Icons.Rounded.CheckCircle else icon,
                            contentDescription = null,
                            tint = if (completed) {
                                MaterialTheme.colorScheme.onTertiaryContainer
                            } else {
                                MaterialTheme.colorScheme.primary
                            },
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        text = description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                FilledTonalButton(
                    onClick = onAction,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag(testTag),
                ) {
                    Text(actionLabel)
                }
            }
        }
    }
}

@Composable
private fun DiagnosticsConsoleCard(
    events: List<DiagnosticEvent>,
    onCopy: () -> Unit,
    onClear: () -> Unit,
) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Terminal,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.diag_title),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    onClick = onCopy,
                    modifier = Modifier.testTag("copy_diagnostics_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ContentCopy,
                        contentDescription = stringResource(R.string.cd_copy_logs),
                        modifier = Modifier.size(18.dp),
                    )
                }
                IconButton(
                    onClick = onClear,
                    modifier = Modifier.testTag("clear_diagnostics_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = stringResource(R.string.cd_clear_logs),
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            if (events.isEmpty()) {
                Text(
                    text = stringResource(R.string.diag_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    events.take(15).forEach { event ->
                        val accentColor = when (event.severity) {
                            EventSeverity.TRIGGER -> MaterialTheme.colorScheme.primary
                            EventSeverity.SUCCESS -> MaterialTheme.colorScheme.tertiary
                            EventSeverity.WARNING -> MaterialTheme.colorScheme.secondary
                            EventSeverity.ERROR -> MaterialTheme.colorScheme.error
                            EventSeverity.INFO -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Text(
                                text = event.timestamp,
                                fontFamily = MonoFontFamily,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = "[${event.tag}]",
                                fontFamily = MonoFontFamily,
                                fontWeight = FontWeight.SemiBold,
                                style = MaterialTheme.typography.labelSmall,
                                color = accentColor,
                            )
                            Text(
                                text = event.message,
                                fontFamily = MonoFontFamily,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }
    }
}
