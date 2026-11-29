package com.raven.app.feature.settings

import android.app.Activity
import android.app.KeyguardManager
import android.content.pm.PackageManager
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import androidx.annotation.MainThread
import androidx.annotation.RequiresApi
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.security.PrivacyLockStore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Authenticates the private library independently of the app lock. Call from the main thread. */
class PrivateSpaceCoordinator(
    private val pinStore: PrivacyLockStore,
    private val access: PrivateLibraryAccess,
    private val dispatchers: AppDispatchers,
) {
    enum class PinResult { SUCCESS, INCORRECT, LOCKED_OUT, UNAVAILABLE }

    private val pinMutex = Mutex()
    private var foreground = false
    private var authorizationGeneration = 0L
    private var biometricSignal: CancellationSignal? = null
    val session = access.session

    @MainThread
    fun onForegroundChanged(isForeground: Boolean) {
        foreground = isForeground
        if (!isForeground) lock()
    }

    @MainThread
    fun lock() {
        authorizationGeneration += 1
        val pending = biometricSignal
        biometricSignal = null
        pending?.cancel()
        access.lock()
    }

    suspend fun hasPin(): Boolean = withContext(dispatchers.io) { pinStore.hasPin() }

    @MainThread
    suspend fun setPin(pin: String): Boolean = pinMutex.withLock {
        if (!foreground || session.value.restoring || !PrivacyLockStore.isValidPinFormat(pin)) return@withLock false
        val generation = authorizationGeneration
        val restoreEpoch = session.value.restoreEpoch
        val hasPin = hasPin()
        val hasPrivateData = access.current(includeUnlocked = false).hasPrivateData
        if ((hasPin || hasPrivateData) && !session.value.unlocked) return@withLock false
        if (!canAcceptAuthentication(generation, restoreEpoch)) return@withLock false
        withContext(dispatchers.io) { pinStore.setPin(pin) }
        if (!hasPin && !hasPrivateData) access.unlock()
        true
    }

    @MainThread
    suspend fun unlockWithPin(pin: String): PinResult = pinMutex.withLock {
        if (!foreground || session.value.restoring) return@withLock PinResult.UNAVAILABLE
        val generation = authorizationGeneration
        val restoreEpoch = session.value.restoreEpoch
        val result = withContext(dispatchers.io) {
            val now = System.currentTimeMillis()
            when {
                !pinStore.hasPin() -> PinResult.UNAVAILABLE
                pinStore.attemptState(now).lockoutUntilEpochMs > now -> PinResult.LOCKED_OUT
                pinStore.verifyPin(pin) -> {
                    pinStore.clearAttempts()
                    PinResult.SUCCESS
                }
                else -> {
                    val attempts = pinStore.registerFailedAttempt(
                        nowMs = now,
                        maxAttempts = AppLockSessionCoordinator.MAX_PIN_ATTEMPTS,
                        lockoutDurationMs = AppLockSessionCoordinator.LOCKOUT_DURATION_MS,
                    )
                    if (attempts.lockoutUntilEpochMs > now) PinResult.LOCKED_OUT else PinResult.INCORRECT
                }
            }
        }
        if (!canAcceptAuthentication(generation, restoreEpoch)) return@withLock PinResult.UNAVAILABLE
        if (result == PinResult.SUCCESS) access.unlock()
        result
    }

    fun canAuthenticateBiometric(activity: Activity): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        if (Build.VERSION.SDK_INT == Build.VERSION_CODES.P) {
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

    fun canAuthenticateDeviceCredential(activity: Activity): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        val keyguard = activity.getSystemService(KeyguardManager::class.java) ?: return false
        if (!keyguard.isDeviceSecure) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val manager = activity.getSystemService(BiometricManager::class.java) ?: return false
            val allowed = BiometricManager.Authenticators.BIOMETRIC_STRONG or
                BiometricManager.Authenticators.DEVICE_CREDENTIAL
            return manager.canAuthenticate(allowed) == BiometricManager.BIOMETRIC_SUCCESS
        }
        return true
    }

    @MainThread
    @RequiresApi(Build.VERSION_CODES.P)
    fun unlockWithBiometric(
        activity: Activity,
        allowDeviceCredential: Boolean = false,
        onError: (String) -> Unit,
    ): CancellationSignal? {
        val eligible = if (allowDeviceCredential) {
            canAuthenticateBiometric(activity) || canAuthenticateDeviceCredential(activity)
        } else {
            canAuthenticateBiometric(activity)
        }
        if (!foreground || session.value.restoring || activity.isFinishing || activity.isDestroyed || !eligible) return null
        biometricSignal?.cancel()
        val generation = authorizationGeneration
        val restoreEpoch = session.value.restoreEpoch
        val signal = CancellationSignal().also { biometricSignal = it }
        val useDeviceCredential = allowDeviceCredential && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            canAuthenticateDeviceCredential(activity)
        val prompt = BiometricPrompt.Builder(activity)
            .setTitle("解锁私密空间")
        if (useDeviceCredential) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                prompt.setAllowedAuthenticators(
                    BiometricManager.Authenticators.BIOMETRIC_STRONG or
                        BiometricManager.Authenticators.DEVICE_CREDENTIAL,
                )
            } else {
                @Suppress("DEPRECATION")
                prompt.setDeviceCredentialAllowed(true)
            }
        } else {
            prompt.setNegativeButton("取消", activity.mainExecutor) { _, _ -> }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                prompt.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            }
        }
        try {
            prompt.build().authenticate(signal, activity.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                    if (biometricSignal !== signal) return
                    biometricSignal = null
                    if (canAcceptAuthentication(generation, restoreEpoch) && !signal.isCanceled &&
                        !activity.isFinishing && !activity.isDestroyed
                    ) {
                        access.unlock()
                    }
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                    if (biometricSignal !== signal) return
                    biometricSignal = null
                    if (canAcceptAuthentication(generation, restoreEpoch) && !signal.isCanceled &&
                        errorCode != BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED
                    ) {
                        onError(errString?.toString().orEmpty())
                    }
                }
            })
        } catch (_: RuntimeException) {
            biometricSignal = null
            onError("生物识别或系统解锁暂不可用")
            return null
        }
        return signal
    }

    private fun canAcceptAuthentication(generation: Long, restoreEpoch: Long): Boolean =
        foreground && generation == authorizationGeneration && !session.value.restoring &&
            restoreEpoch == session.value.restoreEpoch
}
