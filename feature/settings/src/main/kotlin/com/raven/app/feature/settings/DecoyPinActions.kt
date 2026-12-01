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
internal fun DecoyPinActions(
    hasDecoyPin: Boolean,
    onSaveDecoyPin: SaveVerifiedPin,
    form: PinEditorState,
    handleDismiss: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (hasDecoyPin) {
            SettingsSecondaryButton(
                text = "清除访客 PIN",
                destructive = true,
                enabled = !form.busy,
                onClick = {
                    if (!form.biometricVerified && form.currentPin.isBlank()) {
                        form.error = "清除访客 PIN 前请先输入当前主 PIN 或通过生物识别验证"
                    } else {
                        form.error = null
                        form.confirmClear = true
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .testTag("settings_decoy_clear_button"),
            )
        } else {
            SettingsSecondaryButton(
                text = "取消",
                onClick = handleDismiss,
                modifier = Modifier.weight(1f),
            )
        }
        SettingsPrimaryButton(
            text = "保存访客 PIN",
            loading = form.busy,
            enabled = !form.busy,
            onClick = {
                val validationError = when {
                    !form.biometricVerified && form.currentPin.isBlank() ->
                        "请先输入当前主 PIN 或使用生物识别验证主身份"
                    !PrivacyLockStore.isValidPinFormat(form.newPin) ->
                        "访客 PIN 必须为 4 到 8 位纯数字"
                    form.newPin != form.confirmation -> "两次输入的访客 PIN 不一致"
                    form.currentPin.isNotBlank() && form.newPin == form.currentPin ->
                        "访客 PIN 不能与主 PIN 相同"
                    else -> null
                }
                if (validationError != null) {
                    form.error = validationError
                } else {
                    form.busy = true
                    form.error = null
                    val candidate = form.newPin
                    val mainPin = form.currentPin.takeIf { it.isNotBlank() }
                    val bioOk = form.biometricVerified
                    onSaveDecoyPin(candidate, mainPin, bioOk) { saved ->
                        form.busy = false
                        if (saved) {
                            form.clearInputs()
                        } else {
                            form.error = "主 PIN 校验未通过或访客 PIN 与主 PIN 冲突"
                        }
                    }
                }
            },
            modifier = Modifier
                .weight(1f)
                .testTag("settings_decoy_save_button"),
        )
    }
}

@Composable
internal fun DecoyClearConfirmation(
    onClearDecoyPin: VerifyCurrentPin,
    form: PinEditorState,
) {
    if (form.confirmClear) {
        RavenConfirmDialog(
            onDismissRequest = { form.confirmClear = false },
            title = "清除访客 / 伪装 PIN？",
            message = "清除后仅保留主应用锁 PIN，锁屏输入原访客 PIN 将不再进入访客视图。",
            confirmLabel = "确认清除",
            destructive = true,
            onConfirm = {
                form.confirmClear = false
                form.busy = true
                val mainPin = form.currentPin.takeIf { it.isNotBlank() }
                val bioOk = form.biometricVerified
                onClearDecoyPin(mainPin, bioOk) { ok ->
                    form.busy = false
                    if (!ok) {
                        form.error = "当前主 PIN 不正确，未能清除访客 PIN"
                    }
                }
            },
            modifier = Modifier.testTag("settings_decoy_clear_confirm_dialog"),
        )
    }
}
