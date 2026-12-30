package com.raven.app

import android.annotation.SuppressLint
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import com.raven.app.core.common.RustParsers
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

    fun resolvePromptPolicy(sdkInt: Int): BiometricPromptPolicy =
        checkNotNull(
            RustParsers.request(780, {
                int(10)
                int(sdkInt)
            }) {
                val mode = when (int()) {
                    0 -> BiometricCapabilityCheckMode.UNSUPPORTED
                    1 -> BiometricCapabilityCheckMode.LEGACY_PROMPT_ONLY
                    2 -> BiometricCapabilityCheckMode.LEGACY_MANAGER
                    3 -> BiometricCapabilityCheckMode.AUTHENTICATORS_MASK
                    else -> error("Invalid Rust biometric capability check mode")
                }
                val applyMask = flag()
                BiometricPromptPolicy(
                    checkMode = mode,
                    allowedAuthenticatorsMask = if (applyMask) ALLOWED_BIOMETRIC_AUTHENTICATORS else null,
                    applyAllowedAuthenticatorsOnBuilder = applyMask,
                )
            },
        ) { "Rust biometric prompt policy (op 780) unavailable" }

    fun canOfferBiometric(
        sdkInt: Int,
        managerAvailable: Boolean,
        canAuthenticateResult: Int?,
    ): Boolean = checkNotNull(
        RustParsers.request(780, {
            int(11)
            int(sdkInt)
            flag(managerAvailable)
            flag(canAuthenticateResult != null)
            int(canAuthenticateResult ?: 0)
            int(BIOMETRIC_RESULT_SUCCESS)
        }) { flag() },
    ) { "Rust biometric availability check (op 780) unavailable" }

    // These inlined codes are compared as integers. The prompt callback is installed on API 28+.
    @SuppressLint("InlinedApi")
    fun shouldReportBiometricError(errorCode: Int): Boolean =
        checkNotNull(
            RustParsers.request(780, {
                int(12)
                int(errorCode)
                int(BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED)
                int(BiometricPrompt.BIOMETRIC_ERROR_CANCELED)
            }) { flag() },
        ) { "Rust biometric error filter (op 780) unavailable" }
}

/**
 * Resolves a neutral biometric prompt title that never leaks the real brand name ("Raven"/"渡鸦")
 * under either default or disguised launcher aliases.
 */
internal fun resolveBiometricPromptTitle(
    activeAlias: LauncherAppearance.Alias,
    aliasLabel: String? = null,
): String = checkNotNull(
    RustParsers.request(780, {
        int(13)
        flag(activeAlias == LauncherAppearance.Alias.DEFAULT)
        text(aliasLabel.orEmpty())
    }) { text() },
) { "Rust biometric prompt title (op 780) unavailable" }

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
    val allowed = checkNotNull(
        RustParsers.request(780, {
            int(14)
            flag(playback != null)
            flag(lockState.lockInitialized)
            flag(lockState.isLocked)
            flag(lockState.isDecoySession)
            text(playback?.mediaId.orEmpty())
            text(playback?.workUrl.orEmpty())
        }) { flag() },
    ) { "Rust active audio route precheck (op 780) unavailable" }
    if (!allowed) return null
    val active = playback ?: return null
    if (!allowsMedia(active.siteId, active.mediaId)) return null
    return RavenRoute.AudioWork(
        siteId = active.siteId.value,
        mediaId = active.mediaId,
        url = active.workUrl,
        title = active.title,
        coverUrl = active.coverUrl,
        queueToken = active.queueToken,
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
