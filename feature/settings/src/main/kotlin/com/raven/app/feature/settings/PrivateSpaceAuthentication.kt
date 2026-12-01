package com.raven.app.feature.settings

import android.os.Build
import android.os.CancellationSignal
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.raven.app.core.designsystem.component.RavenStatusTone

@Composable
internal fun PrivateSpaceAuthentication(
    coordinator: PrivateSpaceCoordinator,
    hasPin: Boolean,
    busy: Boolean,
    onBusyChange: (Boolean) -> Unit,
    onMessage: (String?) -> Unit,
) {
    if (hasPin) {
        PrivateSpacePinForm(
            changingPin = false,
            busy = busy,
            onBusyChange = onBusyChange,
            onMessage = onMessage,
            onSubmit = { pin ->
                when (coordinator.unlockWithPin(pin)) {
                    PrivateSpaceCoordinator.PinResult.SUCCESS -> null
                    PrivateSpaceCoordinator.PinResult.INCORRECT -> "独立 PIN 不正确"
                    PrivateSpaceCoordinator.PinResult.LOCKED_OUT -> "尝试次数过多，请稍后重试"
                    PrivateSpaceCoordinator.PinResult.UNAVAILABLE -> "当前无法验证独立 PIN"
                }
            },
        )
    }
    val activity = LocalContext.current.findActivity()
    var biometricSignal by remember { mutableStateOf<CancellationSignal?>(null) }
    DisposableEffect(biometricSignal) { onDispose { biometricSignal?.cancel() } }
    val canUseBiometric = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
        activity != null &&
        coordinator.canAuthenticateBiometric(activity)
    val canUseDeviceCredential = !hasPin && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
        activity != null &&
        coordinator.canAuthenticateDeviceCredential(activity)
    if (canUseBiometric || canUseDeviceCredential) {
        SettingsSecondaryButton(
            text = if (!hasPin && canUseDeviceCredential) "使用生物识别或系统锁屏解锁" else "使用生物识别解锁",
            enabled = !busy,
            onClick = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    biometricSignal?.cancel()
                    biometricSignal = coordinator.unlockWithBiometric(
                        activity = requireNotNull(activity),
                        allowDeviceCredential = !hasPin,
                        onError = onMessage,
                    )
                }
            },
        )
    } else if (!hasPin) {
        SettingsNoticeBanner("此设备未开启生物识别或系统锁屏密码，请先在系统设置中启用锁屏验证以解锁恢复的私密资料。", tone = RavenStatusTone.WARNING)
    }
}
