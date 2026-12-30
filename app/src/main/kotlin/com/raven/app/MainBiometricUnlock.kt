package com.raven.app

import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import androidx.annotation.RequiresApi
import com.raven.app.feature.settings.AppLockSessionCoordinator
import com.raven.app.feature.settings.LauncherAppearance

internal class MainBiometricUnlock(
    private val activity: MainActivity,
    private val launcherAppearance: LauncherAppearance,
    private val appLockCoordinator: AppLockSessionCoordinator,
) {
    private var biometricCancelSignal: CancellationSignal? = null

    fun canOfferBiometricUnlock(): Boolean {
        val manager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            activity.getSystemService(BiometricManager::class.java)
        } else {
            null
        }
        val result = when {
            manager == null -> null
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> {
                val mask = BiometricAuthPolicy.resolvePromptPolicy(Build.VERSION.SDK_INT).allowedAuthenticatorsMask
                    ?: BiometricAuthPolicy.ALLOWED_BIOMETRIC_AUTHENTICATORS
                manager.canAuthenticate(mask)
            }
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> {
                @Suppress("DEPRECATION")
                manager.canAuthenticate()
            }
            else -> null
        }
        return BiometricAuthPolicy.canOfferBiometric(
            sdkInt = Build.VERSION.SDK_INT,
            managerAvailable = manager != null,
            canAuthenticateResult = result,
        )
    }

    @RequiresApi(Build.VERSION_CODES.P)
    fun triggerBiometricUnlock() {
        cancel()
        val revision = appLockCoordinator.biometricRevision() ?: return
        val signal = CancellationSignal()
        biometricCancelSignal = signal
        val activeAlias = launcherAppearance.activeAlias.value
        val aliasLabel = runCatching { launcherAppearance.label(activeAlias) }.getOrNull()
        val promptPolicy = BiometricAuthPolicy.resolvePromptPolicy(Build.VERSION.SDK_INT)
        val builder = BiometricPrompt.Builder(activity)
            .setTitle(resolveBiometricPromptTitle(activeAlias, aliasLabel))
            .setSubtitle("请验证生物识别以继续使用")
            .setNegativeButton("改用 PIN 密码", activity.mainExecutor) { _, _ -> }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && promptPolicy.applyAllowedAuthenticatorsOnBuilder) {
            promptPolicy.allowedAuthenticatorsMask?.let(builder::setAllowedAuthenticators)
        }
        val prompt = builder.build()
        prompt.authenticate(
            signal,
            activity.mainExecutor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                    if (biometricCancelSignal !== signal || signal.isCanceled) return
                    biometricCancelSignal = null
                    appLockCoordinator.onBiometricUnlocked(revision)
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                    if (biometricCancelSignal !== signal || signal.isCanceled) return
                    biometricCancelSignal = null
                    if (BiometricAuthPolicy.shouldReportBiometricError(errorCode)) {
                        appLockCoordinator.onBiometricError(revision, errString?.toString())
                    }
                }
            },
        )
    }

    fun cancel() {
        val signal = biometricCancelSignal
        biometricCancelSignal = null
        signal?.cancel()
    }
}
