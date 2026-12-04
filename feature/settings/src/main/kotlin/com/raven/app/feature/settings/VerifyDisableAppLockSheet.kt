@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.raven.app.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet

@Composable
internal fun DisableLockActions(
    onDismiss: () -> Unit,
    onConfirmDisable: VerifyCurrentPin,
    form: PinEditorState,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SettingsSecondaryButton(
            text = "取消",
            enabled = !form.busy,
            onClick = {
                form.currentPin = ""
                onDismiss()
            },
            modifier = Modifier.weight(1f),
        )
        SettingsPrimaryButton(
            text = "验证并关闭",
            loading = form.busy,
            enabled = !form.busy && form.currentPin.isNotBlank(),
            onClick = {
                form.busy = true
                form.error = null
                val candidate = form.currentPin
                onConfirmDisable(candidate, false) { ok ->
                    form.busy = false
                    if (ok) {
                        form.currentPin = ""
                    } else {
                        form.error = "当前主 PIN 不正确，请重新输入"
                    }
                }
            },
            modifier = Modifier
                .weight(1f)
                .testTag("settings_disable_lock_confirm_button"),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VerifyDisableAppLockSheet(
    onConfirmDisable: VerifyCurrentPin,
    onDismiss: () -> Unit,
) {
    val form = rememberPinEditorState()

    SecureWindowEffect()
    RavenBottomSheet(
        onDismissRequest = {
            form.signal?.cancel()
            form.currentPin = ""
            onDismiss()
        },
        presentation = com.raven.app.core.designsystem.component.RavenSheetPresentation.Center,
        title = "验证主 PIN 以关闭应用锁",
        subtitle = "为防止旁人误关或绕过锁定，关闭应用锁前需校验当前主 PIN 或生物识别",
        modifier = Modifier.testTag("settings_disable_app_lock_sheet"),
    ) {
        SecureDialogWindowEffect()
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            PinNumberField(form.currentPin, "输入当前主 PIN", "settings_disable_lock_pin_input", ImeAction.Done) {
                form.currentPin = it
                form.error = null
            }

            PinBiometricAction(form, "使用生物识别验证并关闭", "关闭应用启动 PIN 锁", "通过生物识别验证后立即关闭应用锁", enabled = !form.busy) {
                form.busy = true
                onConfirmDisable(null, true) { ok ->
                    form.busy = false
                    if (!ok) form.error = "关闭应用锁失败，请重试"
                }
            }

            PinErrorBanner(form.error)

            DisableLockActions(onDismiss, onConfirmDisable, form)
        }
    }
}
