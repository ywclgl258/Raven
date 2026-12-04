package com.raven.app.core.designsystem.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.triStateToggleable
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.motion.ravenMotionFrameRate
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.designsystem.theme.selectionFill
import com.raven.app.core.designsystem.theme.selectionInkOn
import kotlin.math.abs

private val CheckboxBoxSize = 20.dp

/**
 * Custom-drawn Dark Obsidian rounded checkbox (`6dp` radius, `1dp` optical rim) with
 * Raven Crimson fill and progressive [PathMeasure] checkmark stroke animation.
 * Guarantees a `>= 48dp` interactive touch target when [onCheckedChange] is provided.
 */
@Composable
fun RavenCheckbox(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
) {
    RavenTriStateCheckbox(
        state = ToggleableState(checked),
        onClick = onCheckedChange?.let { callback -> { callback(!checked) } },
        modifier = modifier,
        enabled = enabled,
        interactionSource = interactionSource,
    )
}

/**
 * Custom-drawn Dark Obsidian tri-state checkbox supporting [ToggleableState.Off],
 * [ToggleableState.On], and [ToggleableState.Indeterminate] (precision horizontal bar).
 * Guarantees a `>= 48dp` interactive touch target when [onClick] is provided; when `null`,
 * renders as a pure visual indicator for parent full-row toggleables.
 */
@Composable
fun RavenTriStateCheckbox(
    state: ToggleableState,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
) {
    val feedback = LocalRavenFeedback.current
    val interactiveModifier = if (onClick != null) {
        Modifier
            .minimumInteractiveComponentSize()
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .ravenSpringPress(interactionSource = interactionSource, enabled = enabled)
            .triStateToggleable(
                state = state,
                enabled = enabled,
                interactionSource = interactionSource,
                indication = null,
                role = Role.Checkbox,
                onClick = {
                    feedback.perform(
                        if (state == ToggleableState.Off) {
                            RavenFeedbackEffect.TOGGLE_ON
                        } else {
                            RavenFeedbackEffect.TOGGLE_OFF
                        },
                    )
                    onClick()
                },
            )
    } else {
        Modifier
    }
    Box(modifier = modifier.then(interactiveModifier), contentAlignment = Alignment.Center) {
        RavenCheckboxIndicator(state, enabled, interactionSource)
    }
}

@Composable
private fun RavenCheckboxIndicator(
    state: ToggleableState,
    enabled: Boolean,
    interactionSource: MutableInteractionSource,
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val reduceTransparency = LocalReduceTransparency.current
    val isFocused by interactionSource.collectIsFocusedAsState()
    val isActive = state != ToggleableState.Off
    val targetCheck = if (state == ToggleableState.On) 1f else 0f
    val targetDash = if (state == ToggleableState.Indeterminate) 1f else 0f
    val checkProgressState = animateCheckboxMark(targetCheck, motionReduced, "ravenCheckboxStroke", quickRetraction = true)
    val dashProgressState = animateCheckboxMark(targetDash, motionReduced, "ravenCheckboxIndeterminate")
    val fillColor = animateColorAsState(
        targetValue = colors.selectionFill(active = isActive, enabled = enabled, inactiveFill = colors.surface2),
        animationSpec = if (motionReduced) snap() else tween(RavenMotion.CHIP_TRANSITION_DURATION_MS),
        label = "ravenCheckboxFill",
    )
    val borderColor = animateColorAsState(
        targetValue = when {
            !enabled -> colors.hairline
            isFocused -> colors.inkPrimary.copy(alpha = 0.88f)
            isActive -> colors.crimson
            else -> colors.outlineSubtle
        },
        animationSpec = if (motionReduced) snap() else tween(RavenMotion.CHIP_TRANSITION_DURATION_MS),
        label = "ravenCheckboxBorder",
    )
    val isAnimating by remember(motionReduced, targetCheck, targetDash) {
        derivedStateOf {
            !motionReduced && (
                abs(checkProgressState.value - targetCheck) > 0.002f ||
                    abs(dashProgressState.value - targetDash) > 0.002f
                )
        }
    }
    val selectedGradientEnd = remember(colors) { colors.checkboxSelectedGradientEnd() }
    val fullCheckPath = remember { Path() }
    val drawnCheckPath = remember { Path() }
    val pathMeasure = remember { PathMeasure() }

    Canvas(Modifier.size(CheckboxBoxSize).ravenMotionFrameRate(active = isAnimating)) {
        val checkProgress = checkProgressState.value.coerceIn(0f, 1f)
        val dashProgress = dashProgressState.value.coerceIn(0f, 1f)
        val fill = fillColor.value
        val glyphColor = colors.selectionInkOn(fill, enabled)
        drawRavenCheckboxBox(
            colors = colors,
            fillColor = fill,
            selectedGradientEnd = if (glyphColor == colors.onCrimson) selectedGradientEnd else fill,
            borderColor = borderColor.value,
            activeProgress = maxOf(checkProgress, dashProgress),
            isActive = isActive,
            enabled = enabled,
            reduceTransparency = reduceTransparency,
            isFocused = isFocused,
        )
        drawRavenCheckboxGlyph(glyphColor, checkProgress, dashProgress, fullCheckPath, drawnCheckPath, pathMeasure)
    }
}

@Composable
private fun animateCheckboxMark(
    target: Float,
    motionReduced: Boolean,
    label: String,
    quickRetraction: Boolean = false,
): State<Float> = animateFloatAsState(
    targetValue = target,
    animationSpec = when {
        motionReduced -> snap()
        quickRetraction && target == 0f -> tween(durationMillis = 120, easing = RavenMotion.HarmonyStandardEasing)
        else -> RavenMotion.interactiveSpringSpec()
    },
    label = label,
)
