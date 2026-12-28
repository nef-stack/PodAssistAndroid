package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BluetoothAudio
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.HeadsetMic
import androidx.compose.material.icons.rounded.Hearing
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.SettingsVoice
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Vibration
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.StemHoldAction
import com.example.data.TargetAssistantType
import com.example.ui.PodVoiceUiState
import kotlin.math.roundToInt

@Composable
fun GesturesScreen(
    uiState: PodVoiceUiState,
    onSelectAssistant: (TargetAssistantType, String, String) -> Unit,
    onToggleScoMonitor: (Boolean) -> Unit,
    onToggleMediaFallback: (Boolean) -> Unit,
    onToggleTriplePress: (Boolean) -> Unit,
    onToggleChime: (Boolean) -> Unit,
    onToggleHaptic: (Boolean) -> Unit,
    onToggleRouteSco: (Boolean) -> Unit,
    onToggleWakeScreen: (Boolean) -> Unit,
    onChangeTriggerDelay: (Int) -> Unit,
    onChangeStemActions: (StemHoldAction, StemHoldAction) -> Unit,
    onApplyAapConfig: () -> Unit,
    onOpenVoiceSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val settings = uiState.settings
    val discovered = uiState.env.discoveredAssistants

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        // Section 1: Target Voice Assistant
        item {
            SectionHeader(
                title = stringResource(R.string.section_target_assistant),
                subtitle = stringResource(R.string.section_target_assistant_desc),
            )
            Spacer(modifier = Modifier.height(10.dp))
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                AssistantOptionCard(
                    title = stringResource(R.string.assistant_google),
                    description = stringResource(R.string.assistant_google_desc),
                    selected = settings.targetAssistant == TargetAssistantType.GOOGLE_GEMINI,
                    onClick = { onSelectAssistant(TargetAssistantType.GOOGLE_GEMINI, "", "") },
                    testTag = "assistant_option_google",
                )
                AssistantOptionCard(
                    title = stringResource(R.string.assistant_gemini_app),
                    description = stringResource(R.string.assistant_gemini_app_desc),
                    selected = settings.targetAssistant == TargetAssistantType.GEMINI_APP,
                    onClick = { onSelectAssistant(TargetAssistantType.GEMINI_APP, "", "") },
                    testTag = "assistant_option_gemini_app",
                )
                AssistantOptionCard(
                    title = stringResource(R.string.assistant_default_system),
                    description = stringResource(R.string.assistant_default_system_desc),
                    selected = settings.targetAssistant == TargetAssistantType.SYSTEM_DEFAULT,
                    onClick = { onSelectAssistant(TargetAssistantType.SYSTEM_DEFAULT, "", "") },
                    testTag = "assistant_option_default",
                )
                AssistantOptionCard(
                    title = stringResource(R.string.assistant_bixby),
                    description = stringResource(R.string.assistant_bixby_desc),
                    selected = settings.targetAssistant == TargetAssistantType.SAMSUNG_BIXBY,
                    onClick = { onSelectAssistant(TargetAssistantType.SAMSUNG_BIXBY, "", "") },
                    testTag = "assistant_option_bixby",
                )

                // Additional installed assistant apps discovered dynamically via PackageManager
                val extraAssistants = discovered.filterNot {
                    it.packageName == "com.google.android.googlequicksearchbox" ||
                        it.packageName == "com.google.android.apps.bard" ||
                        it.packageName == "com.samsung.android.bixby.agent"
                }
                extraAssistants.forEach { assistant ->
                    AssistantOptionCard(
                        title = assistant.label,
                        description = assistant.packageName,
                        selected = settings.targetAssistant == TargetAssistantType.CUSTOM_PACKAGE &&
                            settings.customAssistantPackage == assistant.packageName,
                        onClick = {
                            onSelectAssistant(
                                TargetAssistantType.CUSTOM_PACKAGE,
                                assistant.packageName,
                                assistant.label,
                            )
                        },
                        testTag = "assistant_option_${assistant.packageName}",
                    )
                }
            }
        }

        // Section 2: Interception Channels
        item {
            SectionHeader(title = stringResource(R.string.section_interception_modes))
            Spacer(modifier = Modifier.height(10.dp))
            Surface(
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    // Native HFP Voice Command info row + System Voice Settings link
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SettingsVoice,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp),
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.mode_voice_command_title),
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                text = stringResource(R.string.mode_voice_command_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(
                            onClick = onOpenVoiceSettings,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("open_voice_settings_inline_button"),
                        ) {
                            Text(stringResource(R.string.btn_open_settings))
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    SettingToggleRow(
                        icon = Icons.Rounded.BluetoothAudio,
                        title = stringResource(R.string.mode_sco_monitor_title),
                        description = stringResource(R.string.mode_sco_monitor_desc),
                        checked = settings.scoMonitorEnabled,
                        onCheckedChange = onToggleScoMonitor,
                        testTag = "toggle_sco_monitor",
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    SettingToggleRow(
                        icon = Icons.Rounded.TouchApp,
                        title = stringResource(R.string.mode_media_fallback_title),
                        description = stringResource(R.string.mode_media_fallback_desc),
                        checked = settings.mediaButtonFallbackEnabled,
                        onCheckedChange = onToggleMediaFallback,
                        testTag = "toggle_media_fallback",
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    SettingToggleRow(
                        icon = Icons.Rounded.HeadsetMic,
                        title = stringResource(R.string.mode_triple_press_title),
                        description = stringResource(R.string.mode_triple_press_desc),
                        checked = settings.triplePressTriggerEnabled,
                        onCheckedChange = onToggleTriplePress,
                        testTag = "toggle_triple_press",
                    )
                }
            }
        }

        // Section 3: AirPods 4 Stem Remap via Apple Accessory Protocol (AAP)
        item {
            SectionHeader(
                title = stringResource(R.string.section_aap_title),
                subtitle = stringResource(R.string.section_aap_desc),
            )
            Spacer(modifier = Modifier.height(10.dp))
            Surface(
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    StemSelectorRow(
                        label = stringResource(R.string.aap_left_stem),
                        selected = settings.leftStemAction,
                        onSelect = { onChangeStemActions(it, settings.rightStemAction) },
                        testTagPrefix = "aap_left",
                    )

                    StemSelectorRow(
                        label = stringResource(R.string.aap_right_stem),
                        selected = settings.rightStemAction,
                        onSelect = { onChangeStemActions(settings.leftStemAction, it) },
                        testTagPrefix = "aap_right",
                    )

                    Button(
                        onClick = onApplyAapConfig,
                        enabled = !uiState.env.isApplyingAap,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 50.dp)
                            .testTag("apply_aap_button"),
                    ) {
                        if (uiState.env.isApplyingAap) {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Tune,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                        }
                        Text(stringResource(R.string.aap_apply_button))
                    }
                }
            }
        }

        // Section 4: Siri-Like Experience Settings
        item {
            SectionHeader(title = stringResource(R.string.section_siri_feel))
            Spacer(modifier = Modifier.height(10.dp))
            Surface(
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    SettingToggleRow(
                        icon = Icons.Rounded.NotificationsActive,
                        title = stringResource(R.string.setting_chime_title),
                        description = stringResource(R.string.setting_chime_desc),
                        checked = settings.activationChimeEnabled,
                        onCheckedChange = onToggleChime,
                        testTag = "toggle_activation_chime",
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    SettingToggleRow(
                        icon = Icons.Rounded.Vibration,
                        title = stringResource(R.string.setting_haptic_title),
                        description = stringResource(R.string.setting_haptic_desc),
                        checked = settings.hapticFeedbackEnabled,
                        onCheckedChange = onToggleHaptic,
                        testTag = "toggle_haptic_feedback",
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    SettingToggleRow(
                        icon = Icons.Rounded.Mic,
                        title = stringResource(R.string.setting_sco_title),
                        description = stringResource(R.string.setting_sco_desc),
                        checked = settings.routeBluetoothScoMic,
                        onCheckedChange = onToggleRouteSco,
                        testTag = "toggle_route_sco",
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    SettingToggleRow(
                        icon = Icons.Rounded.LockOpen,
                        title = stringResource(R.string.setting_wake_title),
                        description = stringResource(R.string.setting_wake_desc),
                        checked = settings.wakeLockScreen,
                        onCheckedChange = onToggleWakeScreen,
                        testTag = "toggle_wake_lockscreen",
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    // Trigger delay slider
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.setting_delay_title),
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.primaryContainer,
                            ) {
                                Text(
                                    text = stringResource(R.string.setting_delay_value, settings.triggerDelayMs),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                )
                            }
                        }
                        Text(
                            text = stringResource(R.string.setting_delay_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Slider(
                            value = settings.triggerDelayMs.toFloat(),
                            onValueChange = { onChangeTriggerDelay((it / 20f).roundToInt() * 20) },
                            valueRange = 0f..800f,
                            modifier = Modifier.testTag("trigger_delay_slider"),
                        )
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(12.dp)) }
    }
}

@Composable
private fun SectionHeader(
    title: String,
    subtitle: String? = null,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onBackground,
        )
        if (!subtitle.isNullOrBlank()) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun AssistantOptionCard(
    title: String,
    description: String,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String,
) {
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.medium,
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.outlineVariant
            },
        ),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .testTag(testTag),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Rounded.AutoAwesome,
                contentDescription = null,
                tint = if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.size(22.dp),
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Icon(
                imageVector = if (selected) {
                    Icons.Rounded.CheckCircle
                } else {
                    Icons.Rounded.RadioButtonUnchecked
                },
                contentDescription = null,
                tint = if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.outline
                },
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

@Composable
private fun StemSelectorRow(
    label: String,
    selected: StemHoldAction,
    onSelect: (StemHoldAction) -> Unit,
    testTagPrefix: String,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            val options = listOf(
                StemHoldAction.VOICE_ASSISTANT to Pair(
                    stringResource(R.string.aap_action_assistant),
                    Icons.Rounded.HeadsetMic,
                ),
                StemHoldAction.NOISE_CONTROL to Pair(
                    stringResource(R.string.aap_action_noise),
                    Icons.Rounded.Hearing,
                ),
            )
            options.forEachIndexed { index, (action, pair) ->
                SegmentedButton(
                    selected = selected == action,
                    onClick = { onSelect(action) },
                    shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                    icon = {
                        Icon(
                            imageVector = pair.second,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                    modifier = Modifier.testTag("${testTagPrefix}_${action.name.lowercase()}"),
                ) {
                    Text(
                        text = pair.first,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingToggleRow(
    icon: ImageVector,
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (checked) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.size(22.dp),
        )
        Spacer(modifier = Modifier.width(12.dp))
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
        Spacer(modifier = Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag),
        )
    }
}
