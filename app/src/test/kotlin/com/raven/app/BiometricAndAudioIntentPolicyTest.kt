package com.raven.app

import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import com.raven.app.core.designsystem.component.computePinDotSlotCount
import com.raven.app.core.designsystem.component.isValidPinLength
import com.raven.app.core.designsystem.component.resolvePinDotScaleTarget
import com.raven.app.core.designsystem.component.resolvePinErrorShakeSpec
import com.raven.app.core.media.playback.AudioPlaybackController
import com.raven.app.core.media.playback.AudioPlaybackState
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.feature.settings.AppLockSessionState
import com.raven.app.feature.settings.LauncherAppearance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BiometricAndAudioIntentPolicyTest {

    @Test
    fun `biometric policy gates API 24-27 as unsupported and API 28 as legacy prompt only`() {
        val api27 = BiometricAuthPolicy.resolvePromptPolicy(sdkInt = 27)
        assertEquals(BiometricCapabilityCheckMode.UNSUPPORTED, api27.checkMode)
        assertNull(api27.allowedAuthenticatorsMask)
        assertFalse(api27.applyAllowedAuthenticatorsOnBuilder)
        assertFalse(
            BiometricAuthPolicy.canOfferBiometric(
                sdkInt = 27,
                managerAvailable = true,
                canAuthenticateResult = BiometricManager.BIOMETRIC_SUCCESS,
            ),
        )

        val api28 = BiometricAuthPolicy.resolvePromptPolicy(sdkInt = 28)
        assertEquals(BiometricCapabilityCheckMode.LEGACY_PROMPT_ONLY, api28.checkMode)
        assertNull(api28.allowedAuthenticatorsMask)
        assertFalse(api28.applyAllowedAuthenticatorsOnBuilder)
        assertTrue(
            BiometricAuthPolicy.canOfferBiometric(
                sdkInt = 28,
                managerAvailable = false,
                canAuthenticateResult = null,
            ),
        )
    }

    @Test
    fun `biometric policy uses legacy BiometricManager on API 29 and strong-or-weak authenticators mask on API 30+`() {
        val api29 = BiometricAuthPolicy.resolvePromptPolicy(sdkInt = 29)
        assertEquals(BiometricCapabilityCheckMode.LEGACY_MANAGER, api29.checkMode)
        assertNull(api29.allowedAuthenticatorsMask)
        assertFalse(api29.applyAllowedAuthenticatorsOnBuilder)
        assertTrue(
            BiometricAuthPolicy.canOfferBiometric(
                sdkInt = 29,
                managerAvailable = true,
                canAuthenticateResult = BiometricManager.BIOMETRIC_SUCCESS,
            ),
        )
        assertFalse(
            BiometricAuthPolicy.canOfferBiometric(
                sdkInt = 29,
                managerAvailable = true,
                canAuthenticateResult = BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED,
            ),
        )
        assertFalse(
            BiometricAuthPolicy.canOfferBiometric(
                sdkInt = 29,
                managerAvailable = false,
                canAuthenticateResult = BiometricManager.BIOMETRIC_SUCCESS,
            ),
        )

        for (sdk in listOf(30, 33, 36)) {
            val policy = BiometricAuthPolicy.resolvePromptPolicy(sdkInt = sdk)
            assertEquals(BiometricCapabilityCheckMode.AUTHENTICATORS_MASK, policy.checkMode)
            assertTrue(policy.applyAllowedAuthenticatorsOnBuilder)
            val mask = policy.allowedAuthenticatorsMask
            assertNotNull(mask)
            val expectedMask = BiometricManager.Authenticators.BIOMETRIC_STRONG or
                BiometricManager.Authenticators.BIOMETRIC_WEAK
            assertEquals(expectedMask, mask)
            assertEquals(0, mask!! and BiometricManager.Authenticators.DEVICE_CREDENTIAL)

            assertTrue(
                BiometricAuthPolicy.canOfferBiometric(
                    sdkInt = sdk,
                    managerAvailable = true,
                    canAuthenticateResult = BiometricManager.BIOMETRIC_SUCCESS,
                ),
            )
            assertFalse(
                BiometricAuthPolicy.canOfferBiometric(
                    sdkInt = sdk,
                    managerAvailable = true,
                    canAuthenticateResult = BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE,
                ),
            )
            assertFalse(
                BiometricAuthPolicy.canOfferBiometric(
                    sdkInt = sdk,
                    managerAvailable = true,
                    canAuthenticateResult = BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE,
                ),
            )
            assertFalse(
                BiometricAuthPolicy.canOfferBiometric(
                    sdkInt = sdk,
                    managerAvailable = false,
                    canAuthenticateResult = BiometricManager.BIOMETRIC_SUCCESS,
                ),
            )
        }
    }

    @Test
    fun `biometric error filter ignores user cancel and reports real errors`() {
        assertFalse(BiometricAuthPolicy.shouldReportBiometricError(BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED))
        assertFalse(BiometricAuthPolicy.shouldReportBiometricError(BiometricPrompt.BIOMETRIC_ERROR_CANCELED))
        assertTrue(BiometricAuthPolicy.shouldReportBiometricError(BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT))
        assertTrue(BiometricAuthPolicy.shouldReportBiometricError(BiometricPrompt.BIOMETRIC_ERROR_HW_UNAVAILABLE))
    }

    @Test
    fun `biometric prompt title preserves disguise and never leaks brand name`() {
        assertEquals("验证身份以继续", resolveBiometricPromptTitle(LauncherAppearance.Alias.DEFAULT, "Raven"))
        assertEquals("验证身份以继续", resolveBiometricPromptTitle(LauncherAppearance.Alias.DEFAULT, "渡鸦"))
        assertEquals("验证身份以继续", resolveBiometricPromptTitle(LauncherAppearance.Alias.DEFAULT, "计算器"))

        assertEquals("解锁 计算器", resolveBiometricPromptTitle(LauncherAppearance.Alias.CALCULATOR, "计算器"))
        assertEquals("解锁 备忘录", resolveBiometricPromptTitle(LauncherAppearance.Alias.NOTES, " 备忘录 "))
        assertEquals("验证身份以继续", resolveBiometricPromptTitle(LauncherAppearance.Alias.NOTES, "   "))
        assertEquals("验证身份以继续", resolveBiometricPromptTitle(LauncherAppearance.Alias.NOTES, null))
        assertEquals("验证身份以继续", resolveBiometricPromptTitle(LauncherAppearance.Alias.READER, "Raven 阅读"))
        assertEquals("验证身份以继续", resolveBiometricPromptTitle(LauncherAppearance.Alias.READER, "渡鸦笔记"))
    }

    @Test
    fun `active audio notification route resolves only when unlocked, non-decoy, and allowed by private library`() {
        val samplePlayback = AudioPlaybackState(
            siteId = SiteId.of("asmr"),
            mediaId = "RJ123456",
            workUrl = "https://example.invalid/work/RJ123456",
            title = "Sample Work",
            coverUrl = "https://example.invalid/cover.jpg",
            trackLabels = listOf("Track 1"),
            currentTrackIndex = 0,
            isPlaying = true,
            isBuffering = false,
            positionMs = 15_000L,
            durationMs = 120_000L,
            speed = 1.0f,
        )
        val unlockedState = AppLockSessionState(
            isLocked = false,
            lockInitialized = true,
            isDecoySession = false,
        )

        val resolved = resolveActiveAudioWorkRoute(
            playback = samplePlayback,
            lockState = unlockedState,
            allowsMedia = { siteId, mediaId -> siteId == SiteId.of("asmr") && mediaId == "RJ123456" },
        )
        assertEquals(
            RavenRoute.AudioWork(
                siteId = "asmr",
                mediaId = "RJ123456",
                url = "https://example.invalid/work/RJ123456",
                title = "Sample Work",
                coverUrl = "https://example.invalid/cover.jpg",
            ),
            resolved,
        )

        // Private library denies access -> must block.
        assertNull(
            resolveActiveAudioWorkRoute(
                playback = samplePlayback,
                lockState = unlockedState,
                allowsMedia = { _, _ -> false },
            ),
        )

        // App lock active, uninitialized, or decoy session -> fail-closed without querying private library.
        var queriedWhileBlocked = false
        val blockedStates = listOf(
            AppLockSessionState(isLocked = true, lockInitialized = true, isDecoySession = false),
            AppLockSessionState(isLocked = false, lockInitialized = false, isDecoySession = false),
            AppLockSessionState(isLocked = false, lockInitialized = true, isDecoySession = true),
        )
        for (state in blockedStates) {
            assertNull(
                resolveActiveAudioWorkRoute(
                    playback = samplePlayback,
                    lockState = state,
                    allowsMedia = { _, _ ->
                        queriedWhileBlocked = true
                        true
                    },
                ),
            )
        }
        assertFalse(queriedWhileBlocked)

        // Null playback or blank identifiers -> must return null.
        assertNull(resolveActiveAudioWorkRoute(null, unlockedState) { _, _ -> true })
        assertNull(resolveActiveAudioWorkRoute(samplePlayback.copy(mediaId = "  "), unlockedState) { _, _ -> true })
        assertNull(resolveActiveAudioWorkRoute(samplePlayback.copy(workUrl = ""), unlockedState) { _, _ -> true })
        assertEquals(
            "com.raven.app.extra.OPEN_ACTIVE_AUDIO_WORK",
            AudioPlaybackController.EXTRA_OPEN_ACTIVE_AUDIO_WORK,
        )
    }

    @Test
    fun `lockscreen spring shake spec and pin helpers respect reduced motion and physical bounds`() {
        val normalShake = resolvePinErrorShakeSpec(motionReduced = false)
        assertTrue(normalShake.active)
        assertTrue(normalShake.initialVelocityDpPerSec > 0f)
        assertTrue(normalShake.dampingRatio in 0.1f..0.4f)
        assertTrue(normalShake.stiffness >= 1500f)
        assertTrue(normalShake.visibilityThresholdPx > 0f)

        val reducedShake = resolvePinErrorShakeSpec(motionReduced = true)
        assertFalse(reducedShake.active)
        assertEquals(0f, reducedShake.initialVelocityDpPerSec, 0.0001f)

        val filledScale = resolvePinDotScaleTarget(filled = true, hasError = false)
        val errorScale = resolvePinDotScaleTarget(filled = false, hasError = true)
        val emptyScale = resolvePinDotScaleTarget(filled = false, hasError = false)
        assertTrue(filledScale > 1f)
        assertTrue(emptyScale < 1f)
        assertTrue(filledScale > errorScale)
        assertTrue(errorScale > emptyScale)

        assertEquals(4, computePinDotSlotCount(pinLength = 0, minPinLength = 4, maxPinLength = 8))
        assertEquals(4, computePinDotSlotCount(pinLength = 3, minPinLength = 4, maxPinLength = 8))
        assertEquals(6, computePinDotSlotCount(pinLength = 6, minPinLength = 4, maxPinLength = 8))
        assertEquals(8, computePinDotSlotCount(pinLength = 12, minPinLength = 4, maxPinLength = 8))

        assertFalse(isValidPinLength(pinLength = 3, minPinLength = 4, maxPinLength = 8))
        assertTrue(isValidPinLength(pinLength = 4, minPinLength = 4, maxPinLength = 8))
        assertTrue(isValidPinLength(pinLength = 8, minPinLength = 4, maxPinLength = 8))
        assertFalse(isValidPinLength(pinLength = 9, minPinLength = 4, maxPinLength = 8))
    }
}
