package com.raven.app.feature.settings

import android.os.Build
import android.os.CancellationSignal
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons

internal class PinEditorState {
    var currentPin by mutableStateOf("")
    var newPin by mutableStateOf("")
    var confirmation by mutableStateOf("")
    var error by mutableStateOf<String?>(null)
    var biometricVerified by mutableStateOf(false)
    var busy by mutableStateOf(false)
    var confirmClear by mutableStateOf(false)
    var signal: CancellationSignal? = null

    fun clearInputs() {
        currentPin = ""
        biometricVerified = false
        newPin = ""
        confirmation = ""
    }

    fun dismiss(onDismiss: () -> Unit) {
        signal?.cancel()
        clearInputs()
        error = null
        confirmClear = false
        onDismiss()
    }
}

@Composable
internal fun rememberPinEditorState(): PinEditorState {
    val form = remember { PinEditorState() }
    DisposableEffect(form) { onDispose { form.signal?.cancel() } }
    SecureWindowEffect(enabled = true)
    return form
}

@Composable
internal fun PinNumberField(
    value: String, label: String, tag: String, imeAction: ImeAction, onChange: (String) -> Unit,
) {
    SettingsTextField(
        value = value,
        onValueChange = { if (it.length <= 8 && it.all(Char::isDigit)) onChange(it) },
        modifier = Modifier.testTag(tag),
        options = SettingsTextFieldOptions(
            label = label,
            isPassword = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = imeAction),
        ),
    )
}

@Composable
internal fun PinErrorBanner(error: String?) {
    if (!error.isNullOrBlank()) SettingsNoticeBanner(message = error, tone = RavenStatusTone.ERROR)
}

@Composable
internal fun PinBiometricAction(
    form: PinEditorState, text: String, title: String, subtitle: String, enabled: Boolean = true,
    onSucceeded: () -> Unit,
) {
    val activity = LocalContext.current.findActivity()
    val supported = remember(activity) { canAuthenticateBiometricForPinGuard(activity) }
    if (supported && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && activity != null) {
        SettingsSecondaryButton(
            text = text, icon = RavenIcons.Outlined.Fingerprint, enabled = enabled,
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                form.signal?.cancel()
                form.signal = launchBiometricGuard(activity, title, subtitle, onSucceeded) { form.error = it }
            },
        )
    }
}
