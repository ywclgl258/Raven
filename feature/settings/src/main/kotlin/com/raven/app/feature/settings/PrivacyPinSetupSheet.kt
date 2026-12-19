@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.raven.app.feature.settings

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenBottomSheetStyle
import com.raven.app.core.designsystem.component.RavenSheetCancelAction
import com.raven.app.core.designsystem.component.RavenSheetContentColumn
import com.raven.app.core.designsystem.component.RavenSheetDoneAction
import com.raven.app.core.designsystem.component.RavenStatusTone

@Composable
internal fun MainPinIdentity(hasExistingPin: Boolean, form: PinEditorState) {
    if (hasExistingPin) {
        if (form.biometricVerified) {
            SettingsNoticeBanner(
                title = "已通过生物识别身份验证",
                message = "可继续修改应用锁主 PIN，或清除并关闭应用锁。",
                tone = RavenStatusTone.SUCCESS,
            )
        } else {
            PinNumberField(form.currentPin, "当前主 PIN（修改或清除前必填）", "settings_pin_current_input", ImeAction.Next) {
                form.currentPin = it
                form.error = null
            }
            PinBiometricAction(form, "使用生物识别验证原身份", "验证应用锁身份", "修改或清除应用锁主 PIN 前需先验证") {
                form.biometricVerified = true
                form.error = null
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PrivacyPinSetupSheet(
    hasExistingPin: Boolean,
    onSavePin: SaveVerifiedPin,
    onClearPin: VerifyCurrentPin,
    onDismiss: () -> Unit,
) {
    val form = rememberPinEditorState()
    val handleDismiss = { form.dismiss(onDismiss) }

    if (form.confirmClear) {
        MainPinClearConfirmation(onClearPin, form)
        return
    }
    RavenBottomSheet(
        onDismissRequest = handleDismiss,
        presentation = com.raven.app.core.designsystem.component.RavenSheetPresentation.Center,
        title = if (hasExistingPin) "管理应用解锁 PIN" else "设置应用解锁 PIN",
        subtitle = "4 至 8 位数字，经加盐 PBKDF2 与 AndroidKeyStore 加密保存",
        leadingAction = {
            RavenSheetCancelAction(onClick = handleDismiss, enabled = !form.busy)
        },
        trailingAction = {
            RavenSheetDoneAction(
                text = "保存并启用",
                onClick = { submitMainPin(hasExistingPin, onSavePin, form) },
                enabled = !form.busy,
                loading = form.busy,
                modifier = Modifier.testTag("settings_pin_save_button"),
            )
        },
        modifier = Modifier.testTag("settings_pin_setup_sheet"),
        style = RavenBottomSheetStyle(secure = true),
    ) {
        RavenSheetContentColumn {
            MainPinIdentity(hasExistingPin, form)

            PinNumberField(form.newPin, "输入新 PIN (4–8 位数字)", "settings_pin_new_input", ImeAction.Next) {
                form.newPin = it
                form.error = null
            }
            PinNumberField(form.confirmation, "再次确认 PIN", "settings_pin_confirm_input", ImeAction.Done) {
                form.confirmation = it
                form.error = null
            }

            PinErrorBanner(form.error)

            MainPinActions(hasExistingPin, form)
        }
    }

}
