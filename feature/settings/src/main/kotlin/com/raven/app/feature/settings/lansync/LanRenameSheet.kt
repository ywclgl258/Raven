@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.raven.app.feature.settings.lansync

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenConfirmDialog
import com.raven.app.core.designsystem.component.RavenSheetCancelAction
import com.raven.app.core.designsystem.component.RavenSheetDoneAction
import com.raven.app.core.security.LanSyncCrypto
import com.raven.app.core.security.LanSyncTrustStore
import com.raven.app.core.security.TrustedLanPeer
import com.raven.app.feature.settings.SettingsPrimaryButton
import com.raven.app.feature.settings.SettingsTextField
import com.raven.app.feature.settings.SettingsTextFieldOptions

@Composable
internal fun LanRenameSheet(
    uiState: LanSyncUiState,
    onUpdateDeviceName: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var renameInput by rememberSaveable(uiState.localDeviceName) { mutableStateOf(uiState.localDeviceName) }
    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "修改本机同步名称",
        subtitle = "附近设备发现列表中会显示此名称",
        leadingAction = { RavenSheetCancelAction(onClick = onDismiss) },
        trailingAction = {
            RavenSheetDoneAction(
                text = "保存名称",
                onClick = {
                    val next = renameInput
                    onDismiss()
                    onUpdateDeviceName(next)
                },
                enabled = renameInput.trim().isNotEmpty(),
                modifier = Modifier.testTag("lan_sync_rename_submit"),
            )
        },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SettingsTextField(
                value = renameInput,
                onValueChange = { renameInput = it.take(LanSyncTrustStore.MAX_DEVICE_NAME_LENGTH) },
                modifier = Modifier.testTag("lan_sync_rename_input"),
                options = SettingsTextFieldOptions(
                    label = "设备名称",
                    placeholder = LanSyncTrustStore.DEFAULT_DEVICE_NAME,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                ),
            )
        }
    }
}

@Composable
internal fun LanRemoveTrustedDialog(
    onRemoveTrustedPeer: (String) -> Unit,
    onDismiss: () -> Unit,
    target: TrustedLanPeer,
) {
    RavenConfirmDialog(
        onDismissRequest = onDismiss,
        title = "移除已信任设备？",
        message = "移除「${target.deviceName}」（指纹 ${LanSyncCrypto.deviceFingerprint(target.deviceId)}）后，下次同步需重新输入 6 位配对码或扫码配对。",
        confirmLabel = "确认移除",
        destructive = true,
        onConfirm = {
            onDismiss()
            onRemoveTrustedPeer(target.deviceId)
        },
        modifier = Modifier.testTag("lan_sync_remove_trusted_confirm_dialog"),
    )
}
