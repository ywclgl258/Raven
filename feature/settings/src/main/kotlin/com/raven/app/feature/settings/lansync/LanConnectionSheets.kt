@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.raven.app.feature.settings.lansync

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.designsystem.component.RavenSheetCancelAction
import com.raven.app.core.designsystem.component.RavenSheetDoneAction
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.security.LanSyncCrypto
import com.raven.app.feature.settings.SettingsPrimaryButton
import com.raven.app.feature.settings.SettingsTextField
import com.raven.app.feature.settings.SettingsTextFieldOptions
import androidx.compose.runtime.MutableState

@Composable
internal fun LanPeerPinSheet(
    uiState: LanSyncUiState,
    onSyncWithPeer: (DiscoveredLanPeer, String?, Boolean) -> Unit,
    onDismiss: () -> Unit,
    pinTargetPeer: DiscoveredLanPeer,
) {
    var pinInput by remember(pinTargetPeer.deviceId) { mutableStateOf("") }
    var rememberPeerChecked by rememberSaveable { mutableStateOf(true) }
    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "配对并同步：${pinTargetPeer.deviceName}",
        subtitle = "${pinTargetPeer.host}:${pinTargetPeer.port} · 指纹 ${pinTargetPeer.fingerprint}",
        leadingAction = { RavenSheetCancelAction(onClick = onDismiss) },
        trailingAction = {
            RavenSheetDoneAction(
                text = "立即${uiState.selectedSyncMode.displayLabel}",
                onClick = {
                    val target = pinTargetPeer
                    val code = pinInput
                    val remember = rememberPeerChecked
                    onDismiss()
                    onSyncWithPeer(target, code, remember)
                },
                enabled = pinInput.length == LanSyncCrypto.PIN_LENGTH && !uiState.isBusy,
                modifier = Modifier.testTag("lan_sync_peer_pin_submit"),
            )
        },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SettingsTextField(
                value = pinInput,
                onValueChange = { raw ->
                    pinInput = raw.filter { it in '0'..'9' }.take(LanSyncCrypto.PIN_LENGTH)
                },
                modifier = Modifier.testTag("lan_sync_peer_pin_input"),
                options = SettingsTextFieldOptions(
                    label = "对端设备 6 位配对码",
                    placeholder = "例如 482910",
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.NumberPassword,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            if (LanSyncCrypto.isPairingPin(pinInput) && !uiState.isBusy) {
                                val target = pinTargetPeer
                                val code = pinInput
                                val remember = rememberPeerChecked
                                onDismiss()
                                onSyncWithPeer(target, code, remember)
                            }
                        },
                    ),
                ),
            )

            RavenGroupedSection {
                RavenGroupedSwitchRow(
                    title = "记住此设备",
                    subtitle = "下次自动认证免输配对码",
                    checked = rememberPeerChecked,
                    onCheckedChange = { rememberPeerChecked = it },
                )
            }

        }
    }
}

@Composable
internal fun LanManualConnectSheet(
    uiState: LanSyncUiState,
    onManualSync: (String, String, Boolean) -> Unit,
    onDismiss: () -> Unit,
    endpoint: MutableState<String>,
) {
    var manualEndpointInput by endpoint
    var manualPinInput by remember { mutableStateOf("") }
    var manualRememberChecked by rememberSaveable { mutableStateOf(true) }
    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "手动输入局域网地址",
        subtitle = "仅接受 10.x / 172.16-31.x / 192.168.x 私有地址",
        leadingAction = { RavenSheetCancelAction(onClick = onDismiss) },
        trailingAction = {
            RavenSheetDoneAction(
                text = "连接并${uiState.selectedSyncMode.displayLabel}",
                onClick = {
                    val endpoint = manualEndpointInput
                    val pin = manualPinInput
                    val remember = manualRememberChecked
                    onDismiss()
                    onManualSync(endpoint, pin, remember)
                },
                enabled = manualEndpointInput.isNotBlank() &&
                    manualPinInput.length == LanSyncCrypto.PIN_LENGTH &&
                    !uiState.isBusy,
                modifier = Modifier.testTag("lan_sync_manual_submit"),
            )
        },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SettingsTextField(
                value = manualEndpointInput,
                onValueChange = { manualEndpointInput = it },
                modifier = Modifier.testTag("lan_sync_manual_endpoint_input"),
                options = SettingsTextFieldOptions(
                    label = "对端 IP:端口",
                    placeholder = "192.168.1.20:${LanSyncConstants.DEFAULT_TCP_PORT}",
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Next,
                    ),
                ),
            )
            SettingsTextField(
                value = manualPinInput,
                onValueChange = { raw ->
                    manualPinInput = raw.filter { it in '0'..'9' }.take(LanSyncCrypto.PIN_LENGTH)
                },
                modifier = Modifier.testTag("lan_sync_manual_pin_input"),
                options = SettingsTextFieldOptions(
                    label = "6 位配对码",
                    placeholder = "输入对端显示的 6 位数字",
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.NumberPassword,
                        imeAction = ImeAction.Done,
                    ),
                ),
            )
            RavenGroupedSection {
                RavenGroupedSwitchRow(
                    title = "记住此设备",
                    subtitle = "下次自动发现可免码同步",
                    checked = manualRememberChecked,
                    onCheckedChange = { manualRememberChecked = it },
                )
            }
        }
    }
}
