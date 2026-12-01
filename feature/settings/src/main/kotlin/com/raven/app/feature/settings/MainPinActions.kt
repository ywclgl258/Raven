package com.raven.app.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenConfirmDialog
import com.raven.app.core.security.PrivacyLockStore

@Composable
internal fun MainPinActions(
    hasExistingPin: Boolean,
    onSavePin: SaveVerifiedPin,
    form: PinEditorState,
    handleDismiss: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (hasExistingPin) {
            SettingsSecondaryButton(
                text = "清除并关闭",
                destructive = true,
                enabled = !form.busy,
                onClick = {
                    if (!form.biometricVerified && form.currentPin.isBlank()) {
                        form.error = "清除应用锁前请先输入当前主 PIN 或使用生物识别验证"
                    } else {
                        form.error = null
                        form.confirmClear = true
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .testTag("settings_pin_clear_button"),
            )
        } else {
            SettingsSecondaryButton(
                text = "取消",
                onClick = handleDismiss,
                modifier = Modifier.weight(1f),
            )
        }
        SettingsPrimaryButton(
            text = "保存并启用",
            loading = form.busy,
            enabled = !form.busy,
            onClick = {
                val validationError = when {
                    hasExistingPin && !form.biometricVerified && form.currentPin.isBlank() ->
                        "修改 PIN 前请先输入当前主 PIN 或完成生物识别验证"
                    !PrivacyLockStore.isValidPinFormat(form.newPin) -> "PIN 必须为 4 到 8 位纯数字"
                    form.newPin != form.confirmation -> "两次输入的 PIN 不一致"
                    else -> null
                }
                if (validationError != null) {
                    form.error = validationError
                } else {
                    form.busy = true
                    form.error = null
                    val candidate = form.newPin
                    val oldPin = form.currentPin.takeIf { it.isNotBlank() }
                    val bioOk = form.biometricVerified
                    onSavePin(candidate, oldPin, bioOk) { saved ->
                        form.busy = false
                        if (saved) {
                            form.clearInputs()
                        } else {
                            form.error = if (hasExistingPin && !bioOk) {
                                "当前主 PIN 不正确或保存失败，请重试"
                            } else {
                                "保存 PIN 失败，请重试"
                            }
                        }
                    }
                }
            },
            modifier = Modifier
                .weight(1f)
                .testTag("settings_pin_save_button"),
        )
    }
}

@Composable
internal fun MainPinClearConfirmation(
    onClearPin: VerifyCurrentPin,
    form: PinEditorState,
) {
    if (form.confirmClear) {
        RavenConfirmDialog(
            onDismissRequest = { form.confirmClear = false },
            title = "清除并关闭应用锁？",
            message = "将永久移除应用锁主 PIN 及已配置的访客/伪装 PIN，应用启动与从后台返回时将不再要求解锁验证。",
            confirmLabel = "确认清除并关闭",
            destructive = true,
            onConfirm = {
                form.confirmClear = false
                form.busy = true
                val oldPin = form.currentPin.takeIf { it.isNotBlank() }
                val bioOk = form.biometricVerified
                onClearPin(oldPin, bioOk) { cleared ->
                    form.busy = false
                    if (cleared) {
                        form.clearInputs()
                    } else {
                        form.error = "当前主 PIN 不正确，未能清除应用锁"
                    }
                }
            },
            modifier = Modifier.testTag("settings_pin_clear_confirm_dialog"),
        )
    }
}
