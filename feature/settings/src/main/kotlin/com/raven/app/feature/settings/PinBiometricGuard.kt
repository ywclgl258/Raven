package com.raven.app.feature.settings

import android.app.Activity
import android.content.pm.PackageManager
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import androidx.annotation.RequiresApi

internal fun canAuthenticateBiometricForPinGuard(activity: Activity?): Boolean {
    if (activity == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
        return activity.packageManager.hasSystemFeature(PackageManager.FEATURE_FINGERPRINT)
    }
    val manager = activity.getSystemService(BiometricManager::class.java) ?: return false
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS
    } else {
        @Suppress("DEPRECATION")
        manager.canAuthenticate() == BiometricManager.BIOMETRIC_SUCCESS
    }
}

@RequiresApi(Build.VERSION_CODES.P)
internal fun launchBiometricGuard(
    activity: Activity,
    title: String,
    subtitle: String,
    onSucceeded: () -> Unit,
    onError: (String) -> Unit,
): CancellationSignal? {
    if (activity.isFinishing || activity.isDestroyed) return null
    val signal = CancellationSignal()
    val builder = BiometricPrompt.Builder(activity)
        .setTitle(title)
        .setSubtitle(subtitle)
        .setNegativeButton("取消", activity.mainExecutor) { _, _ -> }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        builder.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
    }
    return try {
        builder.build().authenticate(
            signal,
            activity.mainExecutor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                    if (!signal.isCanceled && !activity.isFinishing && !activity.isDestroyed) {
                        onSucceeded()
                    }
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                    if (!signal.isCanceled && errorCode != BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED) {
                        onError(errString?.toString().orEmpty().ifBlank { "生物识别验证失败" })
                    }
                }
            },
        )
        signal
    } catch (_: RuntimeException) {
        onError("当前设备生物识别验证暂不可用")
        null
    }
}
