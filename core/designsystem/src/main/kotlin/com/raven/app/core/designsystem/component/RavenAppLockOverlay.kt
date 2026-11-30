package com.raven.app.core.designsystem.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.raven.app.core.designsystem.motion.ravenMotionFrameRate
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.RavenTabularTextStyle
import com.raven.app.core.designsystem.theme.ravenInteractiveLight
import com.raven.app.core.designsystem.theme.ravenSpringPress
import kotlinx.coroutines.launch

private const val PIN_SHAKE_INITIAL_VELOCITY_DP_PER_SEC: Float = 960f
private const val PIN_SHAKE_DAMPING_RATIO: Float = 0.24f
private const val PIN_SHAKE_STIFFNESS: Float = 2200f
private const val PIN_SHAKE_VISIBILITY_THRESHOLD_PX: Float = 0.5f

private const val PIN_DOT_FILLED_SCALE: Float = 1.15f
private const val PIN_DOT_EMPTY_SCALE: Float = 0.88f
private const val PIN_DOT_ERROR_SCALE: Float = 0.94f
private const val PIN_PAD_PRESSED_SCALE: Float = 0.935f

private val PinDotFillSpring = spring(
    dampingRatio = 0.52f,
    stiffness = 700f,
    visibilityThreshold = 0.002f,
)
private val PinDotClearSpring = spring(
    dampingRatio = 0.78f,
    stiffness = 560f,
    visibilityThreshold = 0.002f,
)

/**
 * Physical damped-spring specification for PIN entry error rejection shake.
 * Uses a high-stiffness, low-damping spring kicked by [initialVelocityDpPerSec] back to `0f`,
 * or disables motion completely when [active] is false under reduced motion.
 */
@Immutable
data class PinErrorShakeSpec(
    val active: Boolean,
    val initialVelocityDpPerSec: Float,
    val dampingRatio: Float,
    val stiffness: Float,
    val visibilityThresholdPx: Float,
)

/** Resolves the damped-spring error shake spec while honoring [motionReduced]. */
fun resolvePinErrorShakeSpec(motionReduced: Boolean): PinErrorShakeSpec =
    if (motionReduced) {
        PinErrorShakeSpec(
            active = false,
            initialVelocityDpPerSec = 0f,
            dampingRatio = 1f,
            stiffness = 1f,
            visibilityThresholdPx = PIN_SHAKE_VISIBILITY_THRESHOLD_PX,
        )
    } else {
        PinErrorShakeSpec(
            active = true,
            initialVelocityDpPerSec = PIN_SHAKE_INITIAL_VELOCITY_DP_PER_SEC,
            dampingRatio = PIN_SHAKE_DAMPING_RATIO,
            stiffness = PIN_SHAKE_STIFFNESS,
            visibilityThresholdPx = PIN_SHAKE_VISIBILITY_THRESHOLD_PX,
        )
    }

/** Resolves the target scale for an individual PIN indicator dot. */
fun resolvePinDotScaleTarget(
    filled: Boolean,
    hasError: Boolean,
): Float = when {
    filled -> PIN_DOT_FILLED_SCALE
    hasError -> PIN_DOT_ERROR_SCALE
    else -> PIN_DOT_EMPTY_SCALE
}

/** Computes how many PIN indicator dot slots should be displayed for the current input length. */
fun computePinDotSlotCount(
    pinLength: Int,
    minPinLength: Int,
    maxPinLength: Int,
): Int {
    val safeMin = minPinLength.coerceAtLeast(1)
    val safeMax = maxPinLength.coerceAtLeast(safeMin)
    return maxOf(safeMin, pinLength.coerceAtLeast(0)).coerceAtMost(safeMax)
}

/** Validates whether a PIN candidate length is within the inclusive `[minPinLength, maxPinLength]` range. */
fun isValidPinLength(
    pinLength: Int,
    minPinLength: Int,
    maxPinLength: Int,
): Boolean {
    val safeMin = minPinLength.coerceAtLeast(1)
    val safeMax = maxPinLength.coerceAtLeast(safeMin)
    return pinLength in safeMin..safeMax
}

/**
 * Full-screen Dark Obsidian PIN lock overlay preventing underlying app content from appearing
 * until verified. Supports 4–8 digit PINs, failure/lockout feedback, and optional biometric trigger.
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
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    val motionReduced = LocalMotionReduced.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    var pin by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }
    var isSubmitting by remember { mutableStateOf(false) }
    var errorShakeTrigger by remember { mutableIntStateOf(0) }
    val shakeOffsetPx = remember { Animatable(0f) }
    val lockedOut = lockoutSecondsRemaining > 0
    val displayError = when {
        lockedOut -> "尝试次数过多，请 ${lockoutSecondsRemaining} 秒后再试"
        !errorMessage.isNullOrBlank() -> errorMessage
        else -> localError
    }

    LaunchedEffect(errorMessage) {
        if (!errorMessage.isNullOrBlank()) {
            errorShakeTrigger++
        }
    }

    LaunchedEffect(errorShakeTrigger) {
        if (errorShakeTrigger <= 0) return@LaunchedEffect
        val shakeSpec = resolvePinErrorShakeSpec(motionReduced = motionReduced)
        if (!shakeSpec.active) {
            shakeOffsetPx.snapTo(0f)
            return@LaunchedEffect
        }
        val velocityPx = with(density) { shakeSpec.initialVelocityDpPerSec.dp.toPx() }
        shakeOffsetPx.snapTo(0f)
        shakeOffsetPx.animateTo(
            targetValue = 0f,
            animationSpec = spring(
                dampingRatio = shakeSpec.dampingRatio,
                stiffness = shakeSpec.stiffness,
                visibilityThreshold = shakeSpec.visibilityThresholdPx,
            ),
            initialVelocity = velocityPx,
        )
    }

    fun attemptUnlock(candidate: String) {
        if (lockedOut || isSubmitting || !isValidPinLength(candidate.length, minPinLength, maxPinLength)) return
        if (onSubmitPinAsync != null) {
            isSubmitting = true
            scope.launch {
                val ok = try {
                    onSubmitPinAsync(candidate)
                } finally {
                    isSubmitting = false
                }
                if (!ok) {
                    feedback.perform(RavenFeedbackEffect.ERROR)
                    errorShakeTrigger++
                    localError = "PIN 密码不正确"
                    pin = ""
                } else {
                    localError = null
                    pin = ""
                }
            }
        } else {
            val ok = onSubmitPin(candidate)
            if (!ok) {
                feedback.perform(RavenFeedbackEffect.ERROR)
                errorShakeTrigger++
                localError = "PIN 密码不正确"
                pin = ""
            } else {
                localError = null
                pin = ""
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {},
            )
            .testTag("raven_app_lock_overlay"),
        contentAlignment = Alignment.Center,
    ) {
        RavenAmbientBackdrop(
            modifier = Modifier.matchParentSize(),
            style = RavenAmbientBackdropStyle(
                starDensity = 0.85f,
                glowCenter = Offset(0.5f, 0.24f),
                glowAlpha = 0.13f,
                seed = 19L,
            ),
            glowColor = if (displayError != null) colors.error else colors.crimson,
        )
        Column(
            modifier = Modifier
                .widthIn(max = 360.dp)
                .fillMaxWidth()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 20.dp)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .ravenMotionFrameRate(active = shakeOffsetPx.isRunning, withLayer = false)
                    .graphicsLayer { translationX = shakeOffsetPx.value }
                    .clip(CircleShape)
                    .background(colors.surface2)
                    .border(
                        width = 0.5.dp,
                        color = if (displayError != null) colors.error.copy(alpha = 0.65f) else colors.rimHighlight,
                        shape = CircleShape,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Lock,
                    contentDescription = null,
                    tint = if (displayError != null) colors.error else colors.crimson,
                    modifier = Modifier.size(26.dp),
                )
            }

            Text(
                text = "应用已锁定",
                style = MaterialTheme.typography.headlineSmall,
                color = colors.inkPrimary,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { heading() },
            )

            Text(
                text = displayError ?: subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = if (displayError != null) colors.error else colors.inkSecondary,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics {
                    if (displayError != null) {
                        liveRegion = LiveRegionMode.Assertive
                    }
                },
            )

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
                        contentDescription = "已输入 ${pin.length} 位密码，共 $minPinLength 至 $maxPinLength 位"
                    },
            ) {
                val dotSlots = computePinDotSlotCount(
                    pinLength = pin.length,
                    minPinLength = minPinLength,
                    maxPinLength = maxPinLength,
                )
                val showEmptyError = displayError != null && pin.isEmpty()
                repeat(dotSlots) { idx ->
                    PinIndicatorDot(
                        filled = idx < pin.length,
                        hasError = showEmptyError,
                        motionReduced = motionReduced,
                    )
                }
            }

            val rows = listOf(
                listOf("1", "2", "3"),
                listOf("4", "5", "6"),
                listOf("7", "8", "9"),
                listOf("DEL", "0", "OK"),
            )
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                rows.forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                        row.forEach { key ->
                            val enabledKey = !lockedOut && !isSubmitting && when (key) {
                                "DEL" -> pin.isNotEmpty()
                                "OK" -> pin.length >= minPinLength
                                else -> pin.length < maxPinLength
                            }
                            PinPadButton(
                                label = key,
                                enabled = enabledKey,
                                accent = key == "OK",
                                onClick = {
                                    feedback.perform(RavenFeedbackEffect.TAP)
                                    localError = null
                                    when (key) {
                                        "DEL" -> if (pin.isNotEmpty()) pin = pin.dropLast(1)
                                        "OK" -> attemptUnlock(pin)
                                        else -> {
                                            if (pin.length < maxPinLength) {
                                                pin += key
                                                if (minPinLength == maxPinLength && pin.length == maxPinLength) {
                                                    attemptUnlock(pin)
                                                }
                                            }
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
            }

            if (onBiometricClick != null) {
                RavenSecondaryButton(
                    text = "生物识别解锁",
                    onClick = onBiometricClick,
                    enabled = !lockedOut,
                    leadingIcon = Icons.Rounded.Fingerprint,
                    shape = RavenShapes.PillShape,
                )
            } else {
                Spacer(modifier = Modifier.height(8.dp))
            }
        }
    }
}

@Composable
private fun PinIndicatorDot(
    filled: Boolean,
    hasError: Boolean,
    motionReduced: Boolean,
) {
    val colors = LocalRavenColors.current
    val targetScale = resolvePinDotScaleTarget(filled = filled, hasError = hasError)
    val dotScale = remember { Animatable(targetScale) }
    LaunchedEffect(targetScale, filled, motionReduced) {
        if (motionReduced) {
            dotScale.snapTo(targetScale)
        } else {
            dotScale.animateTo(
                targetValue = targetScale,
                animationSpec = if (filled) PinDotFillSpring else PinDotClearSpring,
            )
        }
    }
    val dotFill by animateColorAsState(
        targetValue = when {
            hasError -> colors.error.copy(alpha = 0.35f)
            filled -> colors.crimson
            else -> colors.surface2
        },
        animationSpec = if (motionReduced) snap() else tween(durationMillis = 120),
        label = "lockPinDotFill",
    )
    val dotBorder by animateColorAsState(
        targetValue = when {
            hasError -> colors.error.copy(alpha = 0.75f)
            filled -> colors.crimson
            else -> colors.hairline
        },
        animationSpec = if (motionReduced) snap() else tween(durationMillis = 120),
        label = "lockPinDotBorder",
    )
    Box(
        modifier = Modifier
            .size(12.dp)
            .ravenMotionFrameRate(active = dotScale.isRunning, withLayer = false)
            .graphicsLayer {
                val s = dotScale.value
                scaleX = s
                scaleY = s
            }
            .clip(CircleShape)
            .background(dotFill)
            .border(0.5.dp, dotBorder, CircleShape),
    )
}

@Composable
private fun PinPadButton(
    label: String,
    enabled: Boolean,
    accent: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val colorAnimDuration = if (isPressed) 60 else 150
    val bg by animateColorAsState(
        targetValue = when {
            !enabled -> colors.surface1
            accent && isPressed -> colors.crimson.copy(alpha = 0.28f)
            accent -> colors.crimson.copy(alpha = 0.16f)
            isPressed -> colors.surface3
            else -> colors.surface2
        },
        animationSpec = if (motionReduced) snap() else tween(durationMillis = colorAnimDuration),
        label = "pinPadBg",
    )
    val fg by animateColorAsState(
        targetValue = when {
            !enabled -> colors.inkTertiary
            accent -> colors.crimson
            else -> colors.inkPrimary
        },
        animationSpec = if (motionReduced) snap() else tween(durationMillis = 120),
        label = "pinPadFg",
    )
    val borderColor by animateColorAsState(
        targetValue = when {
            !enabled -> colors.hairline
            accent && isPressed -> colors.crimson.copy(alpha = 0.72f)
            accent -> colors.crimson.copy(alpha = 0.35f)
            isPressed -> colors.rimHighlight
            else -> colors.hairline
        },
        animationSpec = if (motionReduced) snap() else tween(durationMillis = colorAnimDuration),
        label = "pinPadBorder",
    )
    Box(
        modifier = Modifier
            .defaultMinSize(minWidth = 64.dp, minHeight = 64.dp)
            .size(68.dp)
            .ravenMotionFrameRate(active = isPressed && !motionReduced)
            .ravenSpringPress(
                interactionSource = interactionSource,
                pressedScale = PIN_PAD_PRESSED_SCALE,
                enabled = enabled,
            )
            .clip(CircleShape)
            .background(bg)
            .ravenInteractiveLight(
                interactionSource = interactionSource,
                shape = CircleShape,
                enabled = enabled,
                glowColor = if (accent) colors.accentGlow else colors.interactiveGlow,
            )
            .border(0.5.dp, borderColor, CircleShape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics {
                contentDescription = when (label) {
                    "DEL" -> "退格"
                    "OK" -> "确认解锁"
                    else -> "数字 $label"
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        when (label) {
            "DEL" -> Icon(
                imageVector = Icons.AutoMirrored.Rounded.Backspace,
                contentDescription = null,
                tint = fg,
                modifier = Modifier.size(22.dp),
            )
            "OK" -> Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = null,
                tint = fg,
                modifier = Modifier.size(24.dp),
            )
            else -> Text(
                text = label,
                style = RavenTabularTextStyle.copy(
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Medium,
                ),
                color = fg,
            )
        }
    }
}
