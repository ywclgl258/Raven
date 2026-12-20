package com.raven.app.core.designsystem.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.motion.MorphSpringPreset
import com.raven.app.core.designsystem.motion.RavenMorphIcons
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
    trailingContent: (@Composable () -> Unit)?,
    input: @Composable () -> Unit,
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val reduceTransparency = LocalReduceTransparency.current
    val focus = animateFloatAsState(
        targetValue = if (focused) 1f else 0f,
        animationSpec = if (motionReduced) snap() else tween(
            RavenMotion.CHIP_TRANSITION_DURATION_MS, easing = RavenMotion.HarmonyDecelerationEasing,
        ),
        label = "searchFocus",
    )
    val background = remember(colors.surface2, colors.surface1) {
        Brush.verticalGradient(listOf(colors.surface2, colors.surface1))
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .ravenSearchFieldBorder(focus, reduceTransparency, colors)
            .clip(RavenShapes.ControlShape)
            .background(background)
            .padding(start = 16.dp, end = 4.dp)
            .testTag("raven_search_field"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RavenSearchGlyph(focused)
        Spacer(modifier = Modifier.width(8.dp))
        Box(
            modifier = Modifier.weight(1f).padding(vertical = 10.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (queryIsEmpty) {
                Text(
                    text = placeholder,
                    modifier = Modifier.semantics(mergeDescendants = true) { hideFromAccessibility() },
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
private fun RavenSearchGlyph(focused: Boolean) {
    val colors = LocalRavenColors.current
    val tint = if (focused) colors.crimson else colors.inkSecondary
    RavenMorphIcon(
        glyph = if (focused) RavenMorphIcons.SearchActive else RavenMorphIcons.SearchOutline,
        tint = tint,
        targetTint = tint,
        size = 20.dp,
        strokeWidth = 1.9.dp,
        springPreset = MorphSpringPreset.SNAPPY,
    )
}

private fun Modifier.ravenSearchFieldBorder(
    focus: State<Float>,
    reduceTransparency: Boolean,
    colors: RavenExtendedColors,
): Modifier = drawWithCache {
    val radius = RavenShapes.ControlRadius.toPx()
    val stroke = 1.dp.toPx()
    onDrawWithContent {
        val progress = focus.value
        if (!reduceTransparency && progress > 0f) {
            val spread = 3.dp.toPx() * progress
            drawRoundRect(
                color = colors.accentGlow,
                topLeft = Offset(-spread, -spread),
                size = Size(size.width + spread * 2, size.height + spread * 2),
                cornerRadius = CornerRadius(radius + spread),
                alpha = progress,
            )
        }
        drawContent()
        val width = stroke * (1f + 0.5f * progress)
        val inset = width / 2
        drawRoundRect(
            color = lerp(colors.controlStroke, colors.crimson, progress),
            topLeft = Offset(inset, inset),
            size = Size(size.width - width, size.height - width),
            cornerRadius = CornerRadius(radius - inset),
            style = Stroke(width),
        )
    }
}

@Composable
private fun RavenSearchClearButton(visible: Boolean, motionReduced: Boolean, onClick: () -> Unit) {
    val colors = LocalRavenColors.current
    AnimatedVisibility(
        visible = visible,
        enter = RavenMotion.overlayFadeEnter(motionReduced),
        exit = RavenMotion.overlayFadeExit(motionReduced),
    ) {
        RavenIconButton(
            onClick = onClick,
            enabled = visible,
            modifier = Modifier.testTag("raven_search_clear"),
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
