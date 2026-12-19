package com.raven.app.core.designsystem.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.motion.ravenMotionFrameRate
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.selectionFill
import com.raven.app.core.designsystem.theme.selectionInkOn
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.sqrt

private val SwitchTrackWidth = 50.dp
private val SwitchTrackHeight = 28.dp
private val SwitchThumbInset = 3.dp
private const val SWITCH_THUMB_PEAK_SCALE = 1.35f
private const val SWITCH_TRACK_DURATION_MS = 280
private const val SWITCH_TRAVEL_DURATION_MS = 180
private const val SWITCH_STRETCH_DURATION_MS = 72
private const val SWITCH_STIFFNESS = 200f
private const val SWITCH_DAMPING = 14f

// Compose takes a damping ratio. For unit mass, the ratio is c / (2 * sqrt(k)).
private val switchRecoil = spring(
    dampingRatio = SWITCH_DAMPING / (2f * sqrt(SWITCH_STIFFNESS)),
    stiffness = SWITCH_STIFFNESS,
    visibilityThreshold = 0.005f,
)

@Immutable
internal data class RavenSwitchThumbGeometry(
    val leftPx: Float,
    val topPx: Float,
    val widthPx: Float,
    val heightPx: Float,
    val cornerRadiusPx: Float,
)

/** Keeps both ends of the elastic thumb inside the track, including during a reversal. */
internal fun computeRavenSwitchThumbBounds(
    trackWidthPx: Float,
    trackHeightPx: Float,
    insetPx: Float,
    checkedProgress: Float,
    stretchFraction: Float,
): RavenSwitchThumbGeometry {
    val shortestSide = minOf(trackWidthPx, trackHeightPx)
    if (!shortestSide.isFinite() || shortestSide <= 0f || !trackWidthPx.isFinite() || !trackHeightPx.isFinite()) {
        return RavenSwitchThumbGeometry(0f, 0f, 0f, 0f, 0f)
    }
    val inset = if (insetPx.isFinite()) insetPx.coerceIn(0f, shortestSide * 0.45f) else 0f
    val diameter = shortestSide - 2f * inset
    val progress = if (checkedProgress.isFinite()) checkedProgress.coerceIn(0f, 1f) else 0f
    val stretch = if (stretchFraction.isFinite()) stretchFraction.coerceIn(-1f, 1f) else 0f
    val innerWidth = trackWidthPx - 2f * inset
    val width = (diameter * (1f + (SWITCH_THUMB_PEAK_SCALE - 1f) * stretch)).coerceAtMost(innerWidth)
    return RavenSwitchThumbGeometry(
        leftPx = inset + (innerWidth - width) * progress,
        topPx = (trackHeightPx - diameter) * 0.5f,
        widthPx = width,
        heightPx = diameter,
        cornerRadiusPx = minOf(width, diameter) * 0.5f,
    )
}

/** A 48dp toggle, or a visual indicator inside a row that owns the switch semantics. */
@Composable
fun RavenSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
) {
    val feedback = LocalRavenFeedback.current
    val interactive = if (onCheckedChange == null) Modifier else Modifier
        .minimumInteractiveComponentSize()
        .defaultMinSize(minWidth = 52.dp, minHeight = 48.dp)
        .toggleable(
            value = checked,
            enabled = enabled,
            interactionSource = interactionSource,
            indication = null,
            role = Role.Switch,
            onValueChange = { next ->
                feedback.perform(if (next) RavenFeedbackEffect.TOGGLE_ON else RavenFeedbackEffect.TOGGLE_OFF)
                onCheckedChange(next)
            },
        )
    Box(modifier.then(interactive), contentAlignment = Alignment.Center) {
        RavenSwitchTrack(checked, enabled, interactionSource)
    }
}

@Composable
private fun RavenSwitchTrack(checked: Boolean, enabled: Boolean, interactionSource: MutableInteractionSource) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val focused by interactionSource.collectIsFocusedAsState()
    val pressed by interactionSource.collectIsPressedAsState()
    val reduceTransparency = LocalReduceTransparency.current
    val target = if (checked) 1f else 0f
    val position = remember { Animatable(target) }
    val stretch = remember { Animatable(0f) }
    val trackColor = animateColorAsState(
        targetValue = colors.selectionFill(active = checked, enabled = enabled, inactiveFill = colors.surface2),
        animationSpec = if (motionReduced) snap() else tween(SWITCH_TRACK_DURATION_MS),
        label = "ravenSwitchTrack",
    )
    LaunchedEffect(target, motionReduced) {
        if (motionReduced) {
            position.snapTo(target)
            stretch.snapTo(0f)
            return@LaunchedEffect
        }
        if (position.value != target) {
            coroutineScope {
                launch { stretch.animateTo(1f, tween(SWITCH_STRETCH_DURATION_MS)) }
                position.animateTo(target, tween(SWITCH_TRAVEL_DURATION_MS, easing = RavenMotion.HarmonyStandardEasing))
            }
        }
        if (stretch.value != 0f) stretch.animateTo(0f, switchRecoil)
    }

    Canvas(
        modifier = Modifier
            .size(SwitchTrackWidth, SwitchTrackHeight)
            .ravenMotionFrameRate(active = !motionReduced && (position.isRunning || stretch.isRunning)),
    ) {
        val progress = if (motionReduced) target else position.value
        val border = when {
            !enabled -> colors.hairline
            focused -> colors.inkPrimary
            checked -> colors.crimson
            else -> colors.controlStroke
        }
        val fill = trackColor.value
        drawSwitchTrack(fill, border, focused && enabled)
        val thumb = computeRavenSwitchThumbBounds(
            trackWidthPx = size.width,
            trackHeightPx = size.height,
            insetPx = SwitchThumbInset.toPx(),
            checkedProgress = if (isRtl) 1f - progress else progress,
            stretchFraction = if (motionReduced) 0f else stretch.value,
        )
        drawSwitchThumb(thumb, fill, enabled, pressed && !reduceTransparency, colors)
    }
}

private fun DrawScope.drawSwitchThumb(
    thumb: RavenSwitchThumbGeometry,
    fill: Color,
    enabled: Boolean,
    transientClearGlass: Boolean,
    colors: com.raven.app.core.designsystem.theme.RavenExtendedColors,
) {
    if (!transientClearGlass) {
        drawRoundRect(
            color = colors.selectionInkOn(fill, enabled),
            topLeft = Offset(thumb.leftPx, thumb.topPx),
            size = Size(thumb.widthPx, thumb.heightPx),
            cornerRadius = CornerRadius(thumb.cornerRadiusPx),
        )
        return
    }
    drawRoundRect(
        brush = Brush.verticalGradient(
            colors = listOf(
                colors.surface3.copy(alpha = 0.44f),
                colors.surface2.copy(alpha = 0.30f),
                colors.surface1.copy(alpha = 0.40f),
            ),
            startY = thumb.topPx,
            endY = thumb.topPx + thumb.heightPx,
        ),
        topLeft = Offset(thumb.leftPx, thumb.topPx),
        size = Size(thumb.widthPx, thumb.heightPx),
        cornerRadius = CornerRadius(thumb.cornerRadiusPx),
    )
    drawRoundRect(
        color = colors.lightRimTop.copy(alpha = 0.20f),
        topLeft = Offset(thumb.leftPx + 0.75.dp.toPx(), thumb.topPx + 0.75.dp.toPx()),
        size = Size(thumb.widthPx - 1.5.dp.toPx(), thumb.heightPx - 1.5.dp.toPx()),
        cornerRadius = CornerRadius(thumb.cornerRadiusPx),
        style = Stroke(1.dp.toPx()),
    )
}

private fun DrawScope.drawSwitchTrack(fill: Color, border: Color, focused: Boolean) {
    drawRoundRect(color = fill, cornerRadius = CornerRadius(size.minDimension * 0.5f))
    val stroke = (if (focused) 1.5.dp else 1.dp).toPx()
    if (size.minDimension <= stroke) return
    drawRoundRect(
        color = border,
        topLeft = Offset(stroke * 0.5f, stroke * 0.5f),
        size = Size(size.width - stroke, size.height - stroke),
        cornerRadius = CornerRadius((size.minDimension - stroke) * 0.5f),
        style = Stroke(stroke),
    )
}
