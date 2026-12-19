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
internal fun DecoyPinIdentity(form: PinEditorState) {
    if (form.biometricVerified) {
        SettingsNoticeBanner(
            title = "已通过生物识别验证主身份",
            message = "可继续设置或清除访客 PIN。",
            tone = RavenStatusTone.SUCCESS,
        )
    } else {
        PinNumberField(form.currentPin, "当前主 PIN（校验主身份必填）", "settings_decoy_main_pin_input", ImeAction.Next) {
            form.currentPin = it
            form.error = null
        }
        PinBiometricAction(form, "使用生物识别验证主身份", "验证主身份", "管理访客/伪装 PIN 前需先验证") {
            form.biometricVerified = true
            form.error = null
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DecoyPinSetupSheet(
    hasDecoyPin: Boolean,
    onSaveDecoyPin: SaveVerifiedPin,
    onClearDecoyPin: VerifyCurrentPin,
    onDismiss: () -> Unit,
) {
    val form = rememberPinEditorState()
    val handleDismiss = { form.dismiss(onDismiss) }

    if (form.confirmClear) {
        DecoyClearConfirmation(onClearDecoyPin, form)
        return
    }
    RavenBottomSheet(
        onDismissRequest = handleDismiss,
        presentation = com.raven.app.core.designsystem.component.RavenSheetPresentation.Center,
        title = if (hasDecoyPin) "管理访客 / 伪装 PIN" else "设置访客 / 伪装 PIN",
        subtitle = "Decoy Vault · 与主 PIN 隔离存储，绝不纳入加密备份",
        leadingAction = {
            RavenSheetCancelAction(onClick = handleDismiss, enabled = !form.busy)
        },
        trailingAction = {
            RavenSheetDoneAction(
                text = "保存访客 PIN",
                onClick = { submitDecoyPin(onSaveDecoyPin, form) },
                enabled = !form.busy,
                loading = form.busy,
                modifier = Modifier.testTag("settings_decoy_save_button"),
            )
        },
        modifier = Modifier.testTag("settings_decoy_pin_sheet"),
        style = RavenBottomSheetStyle(secure = true),
    ) {
        RavenSheetContentColumn {
            SettingsNoticeBanner(
                title = "访客视图安全说明",
                message = "在应用锁屏输入访客 PIN 后不会报错，而是自动进入安全封面模糊 + 隐藏私密空间的访客视图。访客 PIN 仅以加盐摘要保存在本机硬件密钥库，不纳入任何导出或同步备份，且不能与主 PIN 相同。",
                tone = RavenStatusTone.NEUTRAL,
            )

            DecoyPinIdentity(form)

            PinNumberField(form.newPin, "输入访客 PIN (4–8 位数字，不可与主 PIN 相同)", "settings_decoy_new_pin_input", ImeAction.Next) {
                form.newPin = it
                form.error = null
            }
            PinNumberField(form.confirmation, "再次确认访客 PIN", "settings_decoy_confirm_pin_input", ImeAction.Done) {
                form.confirmation = it
                form.error = null
            }

            PinErrorBanner(form.error)

            DecoyPinActions(hasDecoyPin, form)
        }
    }

}
