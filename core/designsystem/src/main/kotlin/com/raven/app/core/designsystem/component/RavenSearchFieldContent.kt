package com.raven.app.core.designsystem.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.motion.MorphSpringPreset
import com.raven.app.core.designsystem.motion.RAVEN_AMBIENT_MICRO_TARGET_FPS
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.motion.ambientPingPong
import com.raven.app.core.designsystem.motion.rememberRavenAmbientTime
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenShapes

@Composable
internal fun RavenSearchFieldContent(
    focused: Boolean,
    placeholder: String,
    queryIsEmpty: Boolean,
    showClear: Boolean,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
    trailingContent: (@Composable () -> Unit)?,
    input: @Composable () -> Unit,
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val reduceTransparency = LocalReduceTransparency.current
    val focusBreathTime = rememberRavenAmbientTime(
        enabled = focused && !motionReduced,
        targetFps = RAVEN_AMBIENT_MICRO_TARGET_FPS,
        staticTime = 1.2f,
    )
    val capsuleBackground = remember(focused, colors.surface2, colors.surface1, reduceTransparency) {
        if (reduceTransparency) {
            SolidColor(colors.surface2)
        } else if (focused) {
            Brush.verticalGradient(colors = listOf(colors.surface2.copy(alpha = 0.90f), colors.surface1.copy(alpha = 0.94f)))
        } else {
            Brush.verticalGradient(colors = listOf(colors.surface2.copy(alpha = 0.66f), colors.surface1.copy(alpha = 0.78f)))
        }
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .graphicsLayer()
            .ravenSearchFieldBorder(focused, motionReduced, reduceTransparency, focusBreathTime, colors)
            .clip(RavenShapes.PillShape)
            .background(capsuleBackground)
            .padding(start = 14.dp, end = 4.dp)
            .testTag("raven_search_field"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RavenSearchGlyph(focused, motionReduced)
        Spacer(modifier = Modifier.width(10.dp))
        Box(
            modifier = Modifier.weight(1f).padding(vertical = 10.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (queryIsEmpty) {
                Text(
                    text = placeholder,
                    modifier = Modifier.semantics { hideFromAccessibility() },
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.inkQuaternary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            input()
        }
        RavenSearchClearButton(showClear, motionReduced, onClear)
        trailingContent?.invoke()
    }
}

@Composable
private fun RavenSearchGlyph(focused: Boolean, motionReduced: Boolean) {
    val colors = LocalRavenColors.current
    val tint by animateColorAsState(
        targetValue = if (focused) colors.crimson else colors.inkSecondary,
        animationSpec = if (motionReduced) {
            snap()
        } else {
            tween(
                durationMillis = RavenMotion.CHIP_TRANSITION_DURATION_MS,
                easing = RavenMotion.HarmonyDecelerationEasing,
            )
        },
        label = "ravenSearchIconTint",
    )
    RavenMorphIcon(
        glyph = if (focused) RavenMorphIcons.SearchActive else RavenMorphIcons.SearchOutline,
        tint = tint,
        size = 20.dp,
        strokeWidth = 1.9.dp,
        springPreset = MorphSpringPreset.SNAPPY,
    )
}

private fun Modifier.ravenSearchFieldBorder(
    focused: Boolean,
    motionReduced: Boolean,
    reduceTransparency: Boolean,
    focusBreathTime: State<Float>,
    colors: RavenExtendedColors,
): Modifier = drawWithCache {
    val unfocusedBorderBrush = if (reduceTransparency) {
        SolidColor(colors.controlStroke)
    } else {
        Brush.verticalGradient(
            0f to colors.lightRimTop,
            0.5f to colors.hairline,
            1f to colors.lightRimBottom,
        )
    }
    onDrawWithContent {
        val pulse = if (focused && !motionReduced) ambientPingPong(focusBreathTime.value, 1.8f) { it } else 0f
        if (focused && !reduceTransparency) {
            val haloPulse = if (motionReduced) 0.5f else pulse
            val haloSpread = 2.5.dp.toPx()
            drawRoundRect(
                color = colors.accentGlow.copy(alpha = 0.16f + 0.12f * haloPulse),
                topLeft = Offset(-haloSpread, -haloSpread),
                size = Size(size.width + haloSpread * 2f, size.height + haloSpread * 2f),
                cornerRadius = CornerRadius(size.height * 0.5f + haloSpread),
            )
        }
        drawContent()
        val strokePx = if (focused) 1.25.dp.toPx() else if (reduceTransparency) 1.dp.toPx() else 0.75.dp.toPx()
        val inset = strokePx * 0.5f
        val borderSize = Size(size.width - strokePx, size.height - strokePx)
        val innerCorner = CornerRadius(borderSize.height * 0.5f)
        if (focused) {
            val borderPulse = if (motionReduced) 0.6f else pulse
            drawRoundRect(
                color = colors.crimson.copy(alpha = 0.72f + 0.23f * borderPulse),
                topLeft = Offset(inset, inset),
                size = borderSize,
                cornerRadius = innerCorner,
                style = Stroke(width = strokePx),
            )
        } else {
            drawRoundRect(
                brush = unfocusedBorderBrush,
                topLeft = Offset(inset, inset),
                size = borderSize,
                cornerRadius = innerCorner,
                style = Stroke(width = strokePx),
            )
        }
    }
}

@Composable
private fun RavenSearchClearButton(visible: Boolean, motionReduced: Boolean, onClick: () -> Unit) {
    val colors = LocalRavenColors.current
    val enter = if (motionReduced) fadeIn(snap()) else {
        val spec = tween<Float>(RavenMotion.CHIP_TRANSITION_DURATION_MS, easing = RavenMotion.HarmonyDecelerationEasing)
        fadeIn(spec) + scaleIn(animationSpec = spec, initialScale = 0.8f)
    }
    val exit = if (motionReduced) fadeOut(snap()) else {
        val spec = tween<Float>(120, easing = RavenMotion.HarmonyDecelerationEasing)
        fadeOut(spec) + scaleOut(animationSpec = spec, targetScale = 0.8f)
    }
    AnimatedVisibility(visible = visible, enter = enter, exit = exit) {
        RavenIconButton(
            onClick = onClick,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("raven_search_clear"),
            contentDescription = "清除搜索内容",
        ) {
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(colors.surface3)
                    .border(0.5.dp, colors.hairline, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = RavenIcons.Outlined.Close,
                    contentDescription = null,
                    tint = colors.inkSecondary,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
    }
}
