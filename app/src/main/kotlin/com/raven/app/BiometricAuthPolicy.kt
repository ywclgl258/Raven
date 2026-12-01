package com.raven.app

import android.annotation.SuppressLint
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.media.playback.AudioPlaybackController
import com.raven.app.core.media.playback.AudioPlaybackState
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.feature.settings.AppLockSessionState
import com.raven.app.feature.settings.LauncherAppearance

/**
 * Platform-level capability probe strategy for Android's framework biometric APIs across API 24–36.
 */
enum class BiometricCapabilityCheckMode {
    /** API < 28: system BiometricPrompt is unavailable. */
    UNSUPPORTED,

    /** API 28 (Android 9): no BiometricManager exists; expose prompt directly to the system. */
    LEGACY_PROMPT_ONLY,

    /** API 29 (Android 10): probe availability via legacy `BiometricManager.canAuthenticate()`. */
    LEGACY_MANAGER,

    /**
     * API 30+ (Android 11+): probe availability with `BIOMETRIC_STRONG or BIOMETRIC_WEAK` and
     * pass the matching mask to `BiometricPrompt.Builder.setAllowedAuthenticators`.
     */
    AUTHENTICATORS_MASK,
}

/**
 * Pure Kotlin policy describing how to check biometric availability and build `BiometricPrompt`.
 */
data class BiometricPromptPolicy(
    val checkMode: BiometricCapabilityCheckMode,
    val allowedAuthenticatorsMask: Int?,
    val applyAllowedAuthenticatorsOnBuilder: Boolean,
)

/**
 * Pure Kotlin policy for API 28/29/30+ biometric authentication capability gating and error filtering.
 */
object BiometricAuthPolicy {
    const val API_BIOMETRIC_PROMPT: Int = Build.VERSION_CODES.P
    const val API_BIOMETRIC_MANAGER: Int = Build.VERSION_CODES.Q
    const val API_BIOMETRIC_AUTHENTICATORS: Int = Build.VERSION_CODES.R

    // The inlined result code is data. Callers probe the framework manager only on API 29+.
    @SuppressLint("InlinedApi")
    const val BIOMETRIC_RESULT_SUCCESS: Int = BiometricManager.BIOMETRIC_SUCCESS

    /**
     * Allows both Class 3 (Strong) and Class 2 (Weak) biometrics without `DEVICE_CREDENTIAL`,
     * preserving Raven's dedicated encrypted PIN / decoy-PIN negative button flow.
     * The flags are inlined integers. Callers pass this mask to the framework only on API 30+.
     */
    @SuppressLint("InlinedApi")
    const val ALLOWED_BIOMETRIC_AUTHENTICATORS: Int =
        BiometricManager.Authenticators.BIOMETRIC_STRONG or
            BiometricManager.Authenticators.BIOMETRIC_WEAK

    fun resolvePromptPolicy(sdkInt: Int): BiometricPromptPolicy = when {
        sdkInt < API_BIOMETRIC_PROMPT -> BiometricPromptPolicy(
            checkMode = BiometricCapabilityCheckMode.UNSUPPORTED,
            allowedAuthenticatorsMask = null,
            applyAllowedAuthenticatorsOnBuilder = false,
        )
        sdkInt == API_BIOMETRIC_PROMPT -> BiometricPromptPolicy(
            checkMode = BiometricCapabilityCheckMode.LEGACY_PROMPT_ONLY,
            allowedAuthenticatorsMask = null,
            applyAllowedAuthenticatorsOnBuilder = false,
        )
        sdkInt == API_BIOMETRIC_MANAGER -> BiometricPromptPolicy(
            checkMode = BiometricCapabilityCheckMode.LEGACY_MANAGER,
            allowedAuthenticatorsMask = null,
            applyAllowedAuthenticatorsOnBuilder = false,
        )
        else -> BiometricPromptPolicy(
            checkMode = BiometricCapabilityCheckMode.AUTHENTICATORS_MASK,
            allowedAuthenticatorsMask = ALLOWED_BIOMETRIC_AUTHENTICATORS,
            applyAllowedAuthenticatorsOnBuilder = true,
        )
    }

    fun canOfferBiometric(
        sdkInt: Int,
        managerAvailable: Boolean,
        canAuthenticateResult: Int?,
    ): Boolean = when (resolvePromptPolicy(sdkInt).checkMode) {
        BiometricCapabilityCheckMode.UNSUPPORTED -> false
        BiometricCapabilityCheckMode.LEGACY_PROMPT_ONLY -> true
        BiometricCapabilityCheckMode.LEGACY_MANAGER,
        BiometricCapabilityCheckMode.AUTHENTICATORS_MASK,
        -> managerAvailable && canAuthenticateResult == BIOMETRIC_RESULT_SUCCESS
    }

    // These inlined codes are compared as integers. The prompt callback is installed on API 28+.
    @SuppressLint("InlinedApi")
    fun shouldReportBiometricError(errorCode: Int): Boolean =
        errorCode != BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED &&
            errorCode != BiometricPrompt.BIOMETRIC_ERROR_CANCELED
}

/**
 * Resolves a neutral biometric prompt title that never leaks the real brand name ("Raven"/"渡鸦")
 * under either default or disguised launcher aliases.
 */
internal fun resolveBiometricPromptTitle(
    activeAlias: LauncherAppearance.Alias,
    aliasLabel: String? = null,
): String {
    if (activeAlias != LauncherAppearance.Alias.DEFAULT) {
        val clean = aliasLabel?.trim().orEmpty()
        if (clean.isNotEmpty() &&
            !clean.contains("Raven", ignoreCase = true) &&
            !clean.contains("渡鸦")
        ) {
            return "解锁 $clean"
        }
    }
    return "验证身份以继续"
}

/**
 * Resolves the target [RavenRoute.AudioWork] when the user taps the system audio playback
 * notification to enter [MainActivity].
 *
 * Strictly fail-closed: returns `null` when app lock is uninitialized/locked, during a decoy
 * session, when there is no active valid audio work, or when private-library visibility denies
 * access to the active media item.
 */
internal fun resolveActiveAudioWorkRoute(
    playback: AudioPlaybackState?,
    lockState: AppLockSessionState,
    allowsMedia: (SiteId, String) -> Boolean,
): RavenRoute.AudioWork? {
    if (playback == null) return null
    if (!lockState.lockInitialized || lockState.isLocked || lockState.isDecoySession) return null
    if (playback.mediaId.isBlank() || playback.workUrl.isBlank()) return null
    if (!allowsMedia(playback.siteId, playback.mediaId)) return null
    return RavenRoute.AudioWork(
        siteId = playback.siteId.value,
        mediaId = playback.mediaId,
        url = playback.workUrl,
        title = playback.title,
        coverUrl = playback.coverUrl,
        queueToken = playback.queueToken,
    )
}

internal fun resolveActiveAudioWorkRoute(
    controller: AudioPlaybackController,
    lockState: AppLockSessionState,
    privateLibrary: PrivateLibraryAccess,
): RavenRoute.AudioWork? = resolveActiveAudioWorkRoute(
    playback = controller.state.value,
    lockState = lockState,
    allowsMedia = { siteId, mediaId ->
        privateLibrary.snapshot()?.allowsMedia(siteId, mediaId) == true
    },
)
