package com.raven.app.core.designsystem.component

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.snap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.motion.ravenMotionFrameRate
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenShapes
import kotlinx.coroutines.launch

/** Extracts ASCII/Unicode decimal digits from clipboard input up to [maxPinLength] (WCAG 3.3.8). */
internal fun sanitizePastedPin(raw: String, maxPinLength: Int): String =
    raw.filter { it.isDigit() }.take(maxPinLength.coerceAtLeast(0))

/**
 * Full-screen HarmonyOS Dark PIN lock overlay preventing underlying app content from appearing
 * until verified. Supports 4–8 digit PINs, clipboard paste (WCAG 3.3.8), manual confirmation,
 * non-clearing error preservation, failure/lockout feedback, and optional biometric trigger.
 */
@Composable
fun RavenAppLockOverlay(
    modifier: Modifier = Modifier,
    onSubmitPin: (String) -> Boolean = { false },
    errorMessage: String? = null,
    lockoutSecondsRemaining: Int = 0,
    onBiometricClick: (() -> Unit)? = null,
    maxPinLength: Int = 8,
    minPinLength: Int = 4,
    onSubmitPinAsync: (suspend (String) -> Boolean)? = null,
    subtitle: String = "输入 $minPinLength–$maxPinLength 位密码解锁",
) {
    val feedback = LocalRavenFeedback.current
    val motionReduced = LocalMotionReduced.current
    val scope = rememberCoroutineScope()
    var pin by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }
    var isSubmitting by remember { mutableStateOf(false) }
    var errorShakeTrigger by remember { mutableIntStateOf(0) }
    val lockedOut = lockoutSecondsRemaining > 0
    val displayError = when {
        lockedOut -> "尝试次数过多，请 $lockoutSecondsRemaining 秒后再试"
        !errorMessage.isNullOrBlank() -> errorMessage
        else -> localError
    }
    LaunchedEffect(errorMessage) {
        if (!errorMessage.isNullOrBlank()) errorShakeTrigger++
    }
    val shake = rememberPinErrorShake(errorShakeTrigger, motionReduced)

    fun finishUnlock(accepted: Boolean) {
        if (accepted) {
            localError = null
            pin = ""
        } else {
            feedback.perform(RavenFeedbackEffect.ERROR)
            errorShakeTrigger++
            localError = "PIN 密码不正确"
        }
    }

    fun unlock() {
        if (lockedOut || isSubmitting || !isValidPinLength(pin.length, minPinLength, maxPinLength)) return
        val candidate = pin
        if (onSubmitPinAsync == null) {
            finishUnlock(onSubmitPin(candidate))
        } else {
            isSubmitting = true
            scope.launch {
                val accepted = try { onSubmitPinAsync(candidate) } finally { isSubmitting = false }
                finishUnlock(accepted)
            }
        }
    }

    PinLockLayout(modifier, displayError != null) {
        PinLockHeading(displayError, subtitle, shake)
        PinLockDots(pin.length, minPinLength, maxPinLength, displayError != null, motionReduced, shake)
        PinLockKeyboard(pin.length, minPinLength, maxPinLength, !lockedOut && !isSubmitting) { key ->
            feedback.perform(RavenFeedbackEffect.TAP)
            localError = null
            when (key) {
                "DEL" -> pin = pin.dropLast(1)
                "OK" -> unlock()
                else -> if (pin.length < maxPinLength) {
                    pin += key
                }
            }
        }
        PinLockActions(
            enabled = !lockedOut && !isSubmitting,
            maxPinLength = maxPinLength,
            onPastePin = { pasted ->
                localError = null
                pin = pasted
            },
            onBiometricClick = onBiometricClick,
        )
    }
}

@Composable
private fun PinLockDots(
    pinLength: Int,
    minPinLength: Int,
    maxPinLength: Int,
    hasError: Boolean,
    motionReduced: Boolean,
    shakeOffsetPx: Animatable<Float, AnimationVector1D>,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .padding(vertical = 8.dp)
            .ravenMotionFrameRate(active = shakeOffsetPx.isRunning, withLayer = false)
            .graphicsLayer { translationX = shakeOffsetPx.value }
            .animateContentSize(
                animationSpec = if (motionReduced) snap() else RavenMotion.interactiveSpringSpec(),
            )
            .semantics {
                contentDescription = "已输入 $pinLength 位密码，共 $minPinLength 至 $maxPinLength 位"
            },
    ) {
        val dotSlots = computePinDotSlotCount(
            pinLength = pinLength,
            minPinLength = minPinLength,
            maxPinLength = maxPinLength,
        )
        repeat(dotSlots) { idx ->
            PinIndicatorDot(
                filled = idx < pinLength,
                hasError = hasError,
                motionReduced = motionReduced,
            )
        }
    }
}

@Suppress("DEPRECATION")
@Composable
private fun PinLockActions(
    enabled: Boolean,
    maxPinLength: Int,
    onPastePin: (String) -> Unit,
    onBiometricClick: (() -> Unit)?,
) {
    val clipboard = LocalClipboardManager.current
    val feedback = LocalRavenFeedback.current
    Row(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RavenTextButton(
            text = "粘贴 PIN",
            enabled = enabled,
            onClick = {
                val clipText = clipboard.getText()?.text.orEmpty()
                val pasted = sanitizePastedPin(clipText, maxPinLength)
                if (pasted.isNotEmpty()) {
                    feedback.perform(RavenFeedbackEffect.TAP)
                    onPastePin(pasted)
                }
            },
        )
        if (onBiometricClick != null) {
            RavenSecondaryButton(
                text = "生物识别解锁",
                onClick = onBiometricClick,
                enabled = enabled,
                leadingIcon = RavenIcons.Outlined.Fingerprint,
                shape = RavenShapes.PillShape,
            )
        }
    }
    if (onBiometricClick == null) {
        Spacer(modifier = Modifier.height(8.dp))
    }
}
