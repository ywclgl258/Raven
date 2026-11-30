package com.raven.app.core.designsystem.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.selection.triStateToggleable
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.motion.ravenMotionFrameRate
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress
import kotlin.math.abs

// -----------------------------------------------------------------------------
// Pure-Kotlin Geometry & Kinematics Helpers (JVM Unit-Testable)
// -----------------------------------------------------------------------------

@Immutable
internal data class RavenSwitchThumbGeometry(
    val leftPx: Float,
    val topPx: Float,
    val widthPx: Float,
    val heightPx: Float,
    val cornerRadiusPx: Float,
)

/**
 * Computes the RavenSwitch capsule thumb rectangle with Apple HIG horizontal press stretch.
 * The stretched thumb anchors toward the side it rests on so it never overflows the track inset.
 */
internal fun computeRavenSwitchThumbBounds(
    trackWidthPx: Float,
    trackHeightPx: Float,
    insetPx: Float,
    checkedProgress: Float,
    pressStretchFraction: Float,
    maxExtraWidthPx: Float,
): RavenSwitchThumbGeometry {
    if (!trackWidthPx.isFinite() || !trackHeightPx.isFinite() || trackWidthPx <= 0f || trackHeightPx <= 0f) {
        return RavenSwitchThumbGeometry(0f, 0f, 0f, 0f, 0f)
    }
    val safeInset = if (insetPx.isFinite()) insetPx.coerceIn(0f, trackHeightPx * 0.45f) else 0f
    val diameter = (trackHeightPx - safeInset * 2f).coerceAtLeast(1f)
    val clampedProgress = if (checkedProgress.isFinite()) checkedProgress.coerceIn(0f, 1f) else 0f
    val clampedStretch = if (pressStretchFraction.isFinite()) pressStretchFraction.coerceIn(0f, 1f) else 0f
    val availableTravel = (trackWidthPx - safeInset * 2f - diameter).coerceAtLeast(0f)
    val extraWidth = (maxExtraWidthPx.coerceAtLeast(0f) * clampedStretch).coerceAtMost(availableTravel * 0.6f)
    val thumbWidth = diameter + extraWidth
    val travelForWidth = (trackWidthPx - safeInset * 2f - thumbWidth).coerceAtLeast(0f)
    val left = safeInset + travelForWidth * clampedProgress
    return RavenSwitchThumbGeometry(
        leftPx = left,
        topPx = safeInset,
        widthPx = thumbWidth,
        heightPx = diameter,
        cornerRadiusPx = diameter * 0.5f,
    )
}

// -----------------------------------------------------------------------------
// RavenSwitch
// -----------------------------------------------------------------------------

private val SwitchTrackWidth = 50.dp
private val SwitchTrackHeight = 28.dp
private val SwitchThumbInset = 3.dp
private val SwitchThumbPressExtraWidth = 4.5.dp

/**
 * Custom-drawn Dark Obsidian × Apple HIG Precision toggle switch.
 *
 * - Recessed obsidian capsule channel with `0.5dp` optical specular border when unchecked.
 * - Raven Crimson optical depth gradient + subtle ambient inner glow when checked.
 * - Spring-driven circular thumb with horizontal press-stretch physics.
 * - When [onCheckedChange] is non-null, enforces a `>= 48dp` interactive touch target with
 *   [Role.Switch] semantics and [LocalRavenFeedback] tactile/audio dispatch. When `null`,
 *   renders as a pure visual indicator (ideal inside full-row toggleables like [RavenGroupedSwitchRow]).
 */
@Composable
fun RavenSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val reduceTransparency = LocalReduceTransparency.current
    val feedback = LocalRavenFeedback.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val isPressed by interactionSource.collectIsPressedAsState()
    val isFocused by interactionSource.collectIsFocusedAsState()

    val targetProgress = if (checked) 1f else 0f
    val progressState = animateFloatAsState(
        targetValue = targetProgress,
        animationSpec = if (motionReduced) snap() else RavenMotion.interactiveSpringSpec(),
        label = "ravenSwitchProgress",
    )
    val pressStretchState = animateFloatAsState(
        targetValue = if (isPressed && enabled) 1f else 0f,
        animationSpec = if (motionReduced) snap() else RavenMotion.responsiveSpringSpec(),
        label = "ravenSwitchPressStretch",
    )
    val isAnimating = !motionReduced && (
        abs(progressState.value - targetProgress) > 0.002f ||
            abs(pressStretchState.value - (if (isPressed && enabled) 1f else 0f)) > 0.002f
        )

    val interactiveModifier = if (onCheckedChange != null) {
        Modifier
            .minimumInteractiveComponentSize()
            .defaultMinSize(minWidth = 52.dp, minHeight = 48.dp)
            .ravenBurstFeedback(trigger = checked, burstColor = colors.crimson, enabled = enabled)
            .toggleable(
                value = checked,
                enabled = enabled,
                interactionSource = interactionSource,
                indication = null,
                role = Role.Switch,
                onValueChange = { next ->
                    feedback.perform(
                        if (next) RavenFeedbackEffect.TOGGLE_ON else RavenFeedbackEffect.TOGGLE_OFF,
                    )
                    onCheckedChange(next)
                },
            )
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .then(interactiveModifier),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(
            modifier = Modifier
                .size(width = SwitchTrackWidth, height = SwitchTrackHeight)
                .ravenMotionFrameRate(active = isAnimating),
        ) {
            val rawProgress = progressState.value.coerceIn(0f, 1f)
            val visualProgress = if (isRtl) 1f - rawProgress else rawProgress
            val stretch = pressStretchState.value.coerceIn(0f, 1f)
            val corner = CornerRadius(size.height * 0.5f, size.height * 0.5f)
            val disabledAlpha = if (enabled) 1f else 0.44f

            // 1. Track fill: Obsidian recessed channel -> Raven Crimson optical track
            val uncheckedTop = colors.surface2
            val uncheckedBottom = colors.surface3
            val checkedTop = colors.crimson
            val checkedBottom = colors.crimsonFill
            val trackTop = lerp(uncheckedTop, checkedTop, rawProgress).copy(alpha = disabledAlpha)
            val trackBottom = lerp(uncheckedBottom, checkedBottom, rawProgress).copy(alpha = disabledAlpha)

            drawRoundRect(
                brush = Brush.verticalGradient(colors = listOf(trackTop, trackBottom)),
                topLeft = Offset.Zero,
                size = size,
                cornerRadius = corner,
            )

            // 2. Subtle top inner shadow (recessed obsidian channel) or warm Crimson inner glow
            if (!reduceTransparency && enabled) {
                if (rawProgress < 0.98f) {
                    drawRoundRect(
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                colors.canvas.copy(alpha = 0.34f * (1f - rawProgress)),
                                Color.Transparent,
                            ),
                            startY = 0f,
                            endY = size.height * 0.55f,
                        ),
                        topLeft = Offset.Zero,
                        size = size,
                        cornerRadius = corner,
                    )
                }
                if (rawProgress > 0.02f) {
                    drawRoundRect(
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                colors.inkPrimary.copy(alpha = 0.14f * rawProgress),
                                Color.Transparent,
                            ),
                            startY = 0f,
                            endY = size.height * 0.5f,
                        ),
                        topLeft = Offset.Zero,
                        size = size,
                        cornerRadius = corner,
                    )
                }
            }

            // 3. Crisp 0.5dp optical refraction rim (or focus ring)
            val rimStrokePx = if (isFocused && enabled) 1.5.dp.toPx() else 0.5.dp.toPx()
            val halfRim = rimStrokePx * 0.5f
            val rimSize = Size(size.width - rimStrokePx, size.height - rimStrokePx)
            val rimCorner = CornerRadius(rimSize.height * 0.5f, rimSize.height * 0.5f)
            when {
                isFocused && enabled -> {
                    drawRoundRect(
                        color = colors.inkPrimary.copy(alpha = 0.85f),
                        topLeft = Offset(halfRim, halfRim),
                        size = rimSize,
                        cornerRadius = rimCorner,
                        style = Stroke(width = rimStrokePx),
                    )
                }
                reduceTransparency -> {
                    val borderColor = lerp(colors.outlineSubtle, colors.crimson, rawProgress)
                        .copy(alpha = if (enabled) 0.9f else 0.4f)
                    drawRoundRect(
                        color = borderColor,
                        topLeft = Offset(halfRim, halfRim),
                        size = rimSize,
                        cornerRadius = rimCorner,
                        style = Stroke(width = rimStrokePx),
                    )
                }
                else -> {
                    val topRim = lerp(colors.lightRimTop, colors.inkPrimary.copy(alpha = 0.28f), rawProgress)
                        .copy(alpha = (if (enabled) 1f else 0.45f) * 0.24f)
                    val bottomRim = lerp(colors.hairline, colors.crimsonFill.copy(alpha = 0.4f), rawProgress)
                        .copy(alpha = (if (enabled) 1f else 0.4f) * 0.22f)
                    drawRoundRect(
                        brush = Brush.verticalGradient(colors = listOf(topRim, bottomRim)),
                        topLeft = Offset(halfRim, halfRim),
                        size = rimSize,
                        cornerRadius = rimCorner,
                        style = Stroke(width = rimStrokePx),
                    )
                }
            }

            // 4. Precision circular/stretched thumb with contact shadow and specular bevel
            val thumb = computeRavenSwitchThumbBounds(
                trackWidthPx = size.width,
                trackHeightPx = size.height,
                insetPx = SwitchThumbInset.toPx(),
                checkedProgress = visualProgress,
                pressStretchFraction = stretch,
                maxExtraWidthPx = SwitchThumbPressExtraWidth.toPx(),
            )
            val thumbCorner = CornerRadius(thumb.cornerRadiusPx, thumb.cornerRadiusPx)

            // Contact shadow beneath thumb
            if (enabled) {
                drawRoundRect(
                    color = colors.canvas.copy(alpha = 0.36f),
                    topLeft = Offset(thumb.leftPx, thumb.topPx + 1.dp.toPx()),
                    size = Size(thumb.widthPx, thumb.heightPx),
                    cornerRadius = thumbCorner,
                )
            }

            val thumbFill = if (!enabled) {
                colors.inkTertiary.copy(alpha = 0.72f)
            } else {
                lerp(colors.inkSecondary, colors.inkPrimary, 0.35f + 0.65f * rawProgress)
            }
            drawRoundRect(
                color = thumbFill,
                topLeft = Offset(thumb.leftPx, thumb.topPx),
                size = Size(thumb.widthPx, thumb.heightPx),
                cornerRadius = thumbCorner,
            )

            // Subtle specular top crescent on the thumb for jewel-like Apple HIG finish
            if (enabled && !reduceTransparency) {
                drawRoundRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            Color.White.copy(alpha = 0.32f),
                            Color.Transparent,
                        ),
                        startY = thumb.topPx,
                        endY = thumb.topPx + thumb.heightPx * 0.55f,
                    ),
                    topLeft = Offset(thumb.leftPx, thumb.topPx),
                    size = Size(thumb.widthPx, thumb.heightPx),
                    cornerRadius = thumbCorner,
                )
            }
        }
    }
}

// -----------------------------------------------------------------------------
// RavenCheckbox & RavenTriStateCheckbox
// -----------------------------------------------------------------------------

private val CheckboxBoxSize = 20.dp
private val CheckboxCornerRadius = RavenShapes.BadgeRadius // 6.dp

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
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val reduceTransparency = LocalReduceTransparency.current
    val feedback = LocalRavenFeedback.current
    val isFocused by interactionSource.collectIsFocusedAsState()

    val isActive = state != ToggleableState.Off
    val targetCheck = if (state == ToggleableState.On) 1f else 0f
    val targetDash = if (state == ToggleableState.Indeterminate) 1f else 0f
    val checkProgressState = animateFloatAsState(
        targetValue = targetCheck,
        animationSpec = if (motionReduced) {
            snap()
        } else if (state == ToggleableState.On) {
            RavenMotion.interactiveSpringSpec()
        } else {
            tween(durationMillis = 120, easing = RavenMotion.HarmonyStandardEasing)
        },
        label = "ravenCheckboxStroke",
    )
    val dashProgressState = animateFloatAsState(
        targetValue = targetDash,
        animationSpec = if (motionReduced) {
            snap()
        } else {
            RavenMotion.interactiveSpringSpec()
        },
        label = "ravenCheckboxIndeterminate",
    )
    val fillColor by animateColorAsState(
        targetValue = when {
            !enabled && isActive -> colors.crimsonFill.copy(alpha = 0.42f)
            !enabled -> colors.surface1
            isActive -> colors.crimson
            else -> colors.surface2
        },
        animationSpec = if (motionReduced) snap() else tween(RavenMotion.CHIP_TRANSITION_DURATION_MS),
        label = "ravenCheckboxFill",
    )
    val borderColor by animateColorAsState(
        targetValue = when {
            !enabled -> colors.hairline
            isFocused -> colors.inkPrimary.copy(alpha = 0.88f)
            isActive -> colors.crimson
            else -> colors.outlineSubtle
        },
        animationSpec = if (motionReduced) snap() else tween(RavenMotion.CHIP_TRANSITION_DURATION_MS),
        label = "ravenCheckboxBorder",
    )
    val isAnimating = !motionReduced && (
        abs(checkProgressState.value - targetCheck) > 0.002f ||
            abs(dashProgressState.value - targetDash) > 0.002f
        )

    // Reusable paths & measure allocated once per checkbox instance (zero per-frame allocations)
    val fullCheckPath = remember { Path() }
    val drawnCheckPath = remember { Path() }
    val pathMeasure = remember { PathMeasure() }

    val interactiveModifier = if (onClick != null) {
        Modifier
            .minimumInteractiveComponentSize()
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .ravenSpringPress(interactionSource = interactionSource, enabled = enabled)
            .ravenBurstFeedback(trigger = isActive, burstColor = colors.crimson, enabled = enabled)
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

    Box(
        modifier = modifier.then(interactiveModifier),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(
            modifier = Modifier
                .size(CheckboxBoxSize)
                .ravenMotionFrameRate(active = isAnimating),
        ) {
            val radiusPx = CheckboxCornerRadius.toPx()
            val corner = CornerRadius(radiusPx, radiusPx)
            val checkProgress = checkProgressState.value.coerceIn(0f, 1f)
            val dashProgress = dashProgressState.value.coerceIn(0f, 1f)
            val activeProgress = maxOf(checkProgress, dashProgress)

            // Subtle crimson ambient outer aura when active
            if (activeProgress > 0.05f && enabled && !reduceTransparency) {
                val auraSpread = 2.dp.toPx() * activeProgress
                drawRoundRect(
                    color = colors.accentGlow.copy(alpha = 0.24f * activeProgress),
                    topLeft = Offset(-auraSpread, -auraSpread),
                    size = Size(size.width + auraSpread * 2f, size.height + auraSpread * 2f),
                    cornerRadius = CornerRadius(radiusPx + auraSpread, radiusPx + auraSpread),
                )
            }

            // Box body with subtle vertical obsidian/crimson depth
            if (isActive && enabled) {
                drawRoundRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(fillColor, colors.crimsonFill),
                    ),
                    topLeft = Offset.Zero,
                    size = size,
                    cornerRadius = corner,
                )
            } else {
                drawRoundRect(
                    color = fillColor,
                    topLeft = Offset.Zero,
                    size = size,
                    cornerRadius = corner,
                )
            }

            // 1dp precision border + subtle top optical refraction rim
            val strokePx = if (isFocused && enabled) 1.5.dp.toPx() else 1.dp.toPx()
            val inset = strokePx * 0.5f
            val borderSize = Size(size.width - strokePx, size.height - strokePx)
            val innerCorner = CornerRadius((radiusPx - inset).coerceAtLeast(0f))
            drawRoundRect(
                color = borderColor,
                topLeft = Offset(inset, inset),
                size = borderSize,
                cornerRadius = innerCorner,
                style = Stroke(width = strokePx),
            )
            if (enabled && !reduceTransparency && !isFocused) {
                drawRoundRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            colors.lightRimTop.copy(alpha = if (isActive) 0.26f else 0.16f),
                            Color.Transparent,
                        ),
                        startY = 0f,
                        endY = size.height * 0.5f,
                    ),
                    topLeft = Offset(inset, inset),
                    size = borderSize,
                    cornerRadius = innerCorner,
                    style = Stroke(width = 0.75.dp.toPx()),
                )
            }

            val glyphColor = if (enabled) colors.inkPrimary else colors.inkTertiary
            val glyphStrokePx = 2.dp.toPx()

            // Progressive checkmark path drawn via PathMeasure
            if (checkProgress > 0.01f) {
                fullCheckPath.reset()
                fullCheckPath.moveTo(size.width * 0.24f, size.height * 0.52f)
                fullCheckPath.lineTo(size.width * 0.43f, size.height * 0.71f)
                fullCheckPath.lineTo(size.width * 0.77f, size.height * 0.32f)

                pathMeasure.setPath(fullCheckPath, forceClosed = false)
                drawnCheckPath.reset()
                pathMeasure.getSegment(
                    startDistance = 0f,
                    stopDistance = pathMeasure.length * checkProgress,
                    destination = drawnCheckPath,
                    startWithMoveTo = true,
                )
                drawPath(
                    path = drawnCheckPath,
                    color = glyphColor,
                    style = Stroke(
                        width = glyphStrokePx,
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round,
                    ),
                )
            }

            // Precision centered horizontal bar for Indeterminate state
            if (dashProgress > 0.01f) {
                val halfLen = size.width * 0.24f * dashProgress
                drawLine(
                    color = glyphColor,
                    start = Offset(center.x - halfLen, center.y),
                    end = Offset(center.x + halfLen, center.y),
                    strokeWidth = glyphStrokePx,
                    cap = StrokeCap.Round,
                )
            }
        }
    }
}

// -----------------------------------------------------------------------------
// RavenRadioButton
// -----------------------------------------------------------------------------

private val RadioOuterSize = 20.dp

/**
 * Custom-drawn Dark Obsidian precision radio button with Crimson outer halo and spring-scaled
 * core dot. Guarantees a `>= 48dp` interactive touch target when [onClick] is provided.
 */
@Composable
fun RavenRadioButton(
    selected: Boolean,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val reduceTransparency = LocalReduceTransparency.current
    val feedback = LocalRavenFeedback.current
    val isFocused by interactionSource.collectIsFocusedAsState()

    val targetScale = if (selected) 1f else 0f
    val dotScaleState = animateFloatAsState(
        targetValue = targetScale,
        animationSpec = if (motionReduced) snap() else RavenMotion.interactiveSpringSpec(),
        label = "ravenRadioDotScale",
    )
    val ringColor by animateColorAsState(
        targetValue = when {
            !enabled && selected -> colors.crimson.copy(alpha = 0.42f)
            !enabled -> colors.hairline
            isFocused -> colors.inkPrimary.copy(alpha = 0.88f)
            selected -> colors.crimson
            else -> colors.outlineSubtle
        },
        animationSpec = if (motionReduced) snap() else tween(RavenMotion.CHIP_TRANSITION_DURATION_MS),
        label = "ravenRadioRingColor",
    )
    val isAnimating = !motionReduced && abs(dotScaleState.value - targetScale) > 0.002f

    val interactiveModifier = if (onClick != null) {
        Modifier
            .minimumInteractiveComponentSize()
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .ravenSpringPress(interactionSource = interactionSource, enabled = enabled)
            .ravenBurstFeedback(trigger = selected, burstColor = colors.crimson, enabled = enabled)
            .selectable(
                selected = selected,
                enabled = enabled,
                interactionSource = interactionSource,
                indication = null,
                role = Role.RadioButton,
                onClick = {
                    feedback.perform(RavenFeedbackEffect.TAB_SWITCH)
                    onClick()
                },
            )
    } else {
        Modifier
    }

    Box(
        modifier = modifier.then(interactiveModifier),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(
            modifier = Modifier
                .size(RadioOuterSize)
                .ravenMotionFrameRate(active = isAnimating),
        ) {
            val dotScale = dotScaleState.value.coerceIn(0f, 1.15f)
            val outerRadius = size.minDimension * 0.5f

            // Outer Raven Crimson halo when selected
            if (dotScale > 0.05f && enabled && !reduceTransparency) {
                val haloRadius = outerRadius + 3.dp.toPx() * dotScale.coerceAtMost(1f)
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            colors.accentGlow.copy(alpha = 0.34f * dotScale.coerceAtMost(1f)),
                            Color.Transparent,
                        ),
                        center = center,
                        radius = haloRadius,
                    ),
                    radius = haloRadius,
                    center = center,
                )
            }

            // Dark Obsidian core disc
            drawCircle(
                color = if (enabled) colors.surface2 else colors.surface1,
                radius = outerRadius - 0.75.dp.toPx(),
                center = center,
            )

            // Precision outer ring
            val strokePx = lerp(1.5.dp.toPx(), 2.dp.toPx(), dotScale.coerceIn(0f, 1f))
            drawCircle(
                color = ringColor,
                radius = outerRadius - strokePx * 0.5f,
                center = center,
                style = Stroke(width = strokePx),
            )

            // Spring-scaled Crimson center dot
            if (dotScale > 0.01f) {
                val coreRadius = (size.minDimension * 0.23f) * dotScale
                drawCircle(
                    color = if (enabled) colors.crimson else colors.crimson.copy(alpha = 0.45f),
                    radius = coreRadius,
                    center = center,
                )
                if (enabled && !reduceTransparency) {
                    drawCircle(
                        color = colors.inkPrimary.copy(alpha = 0.32f * dotScale.coerceIn(0f, 1f)),
                        radius = coreRadius * 0.38f,
                        center = Offset(center.x - coreRadius * 0.22f, center.y - coreRadius * 0.22f),
                    )
                }
            }
        }
    }
}

private fun lerp(start: Float, stop: Float, fraction: Float): Float =
    start + (stop - start) * fraction
