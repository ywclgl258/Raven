package com.raven.app.feature.settings

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.KeyboardType
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.security.PrivacyLockStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun PrivateSpaceEnrollment(
    busy: Boolean,
    onBusyChange: (Boolean) -> Unit,
    onMessage: (String?) -> Unit,
    onSetPin: suspend (String) -> String?,
) {
    SettingsNoticeBanner(
        "先设置独立 PIN 即可开启私密空间并配置隐藏站点与隐藏片单。",
        tone = RavenStatusTone.NEUTRAL,
    )
    PrivateSpacePinForm(
        changingPin = true,
        busy = busy,
        onBusyChange = onBusyChange,
        onMessage = onMessage,
        onSubmit = onSetPin,
    )
}

@Composable
internal fun PrivateSpacePinForm(
    changingPin: Boolean,
    busy: Boolean,
    onBusyChange: (Boolean) -> Unit,
    onMessage: (String?) -> Unit,
    onSubmit: suspend (String) -> String?,
) {
    val scope = rememberCoroutineScope()
    var pin by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    SettingsTextField(
        value = pin,
        onValueChange = { if (it.length <= 8 && it.all(Char::isDigit)) pin = it },
        options = SettingsTextFieldOptions(
            label = if (changingPin) "新 PIN（4–8 位数字）" else "独立 PIN",
            isPassword = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
        ),
    )
    if (changingPin) {
        SettingsTextField(
            value = confirmation,
            onValueChange = { if (it.length <= 8 && it.all(Char::isDigit)) confirmation = it },
            options = SettingsTextFieldOptions(
                label = "确认新 PIN",
                isPassword = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
            ),
        )
    }
    SettingsPrimaryButton(
        text = if (changingPin) "保存 PIN" else "解锁",
        enabled = !busy && PrivacyLockStore.isValidPinFormat(pin) && (!changingPin || pin == confirmation),
        loading = busy,
        onClick = {
            val candidate = pin
            pin = ""
            confirmation = ""
            onBusyChange(true)
            onMessage(null)
            scope.launch {
                try {
                    onMessage(onSubmit(candidate))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    onMessage("验证暂不可用，请重试")
                } finally {
                    onBusyChange(false)
                }
            }
        },
    )
}
