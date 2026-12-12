package com.raven.app.feature.library

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenMorphIcon
import com.raven.app.core.designsystem.component.ravenBurstFeedback
import com.raven.app.core.designsystem.motion.MorphSpringPreset
import com.raven.app.core.designsystem.motion.RavenMorphGlyph
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenInteractiveLight
import com.raven.app.core.designsystem.theme.tabular

private const val BASE_VALUE_MAX_WIDTH_DP = 148f
private const val MAX_VALUE_WIDTH_FRACTION = 0.45f
private const val COMPACT_ROW_MAX_WIDTH_DP = 320f
private const val COMPACT_ROW_MIN_FONT_SCALE = 1.5f
private const val ESTIMATED_CHAR_WIDTH_DP = 9.5f

/**
 * Font-scale aware metrics of the library morph grouped row.
 *
 * Mirrors the design system `RavenGroupedRowMetrics` (`:core:designsystem`), which stays `internal`
 * there, so the library fork keeps the same
 * `maxValueWidth = (148.dp * fontScale).coerceAtMost(availableWidth * 0.45f)` budget, the same
 * 320dp x 200% font degradation and the same value stacking rule.
 */
@Immutable
private data class LibraryGroupedRowMetrics(
    val horizontalPadding: Dp,
    val iconBadgeSize: Dp,
    val iconSize: Dp,
    val maxValueWidth: Dp,
)

private fun resolveLibraryGroupedRowValueMaxWidthDp(availableWidthDp: Float, fontScale: Float): Float =
    (BASE_VALUE_MAX_WIDTH_DP * fontScale.coerceAtLeast(1f))
        .coerceAtMost(availableWidthDp.coerceAtLeast(0f) * MAX_VALUE_WIDTH_FRACTION)

/**
 * Wraps the numeric readout onto the label column when it cannot fit at the current font scale.
 */
private fun shouldStackLibraryGroupedRowValue(
    value: String,
    availableWidthDp: Float,
    fontScale: Float,
): Boolean {
    if (value.isBlank()) return false
    val safeFontScale = fontScale.coerceAtLeast(1f)
    if (availableWidthDp <= COMPACT_ROW_MAX_WIDTH_DP && safeFontScale >= COMPACT_ROW_MIN_FONT_SCALE) {
        return true
    }
    val estimatedWidthDp = value.length * ESTIMATED_CHAR_WIDTH_DP * safeFontScale
    return estimatedWidthDp > resolveLibraryGroupedRowValueMaxWidthDp(availableWidthDp, safeFontScale)
}

private fun resolveLibraryGroupedRowMetrics(
    availableWidthDp: Float,
    fontScale: Float,
): LibraryGroupedRowMetrics {
    val compact = availableWidthDp <= COMPACT_ROW_MAX_WIDTH_DP && fontScale >= COMPACT_ROW_MIN_FONT_SCALE
    return LibraryGroupedRowMetrics(
        horizontalPadding = if (compact) 12.dp else 16.dp,
        iconBadgeSize = if (compact) 24.dp else 32.dp,
        iconSize = if (compact) 14.dp else 18.dp,
        maxValueWidth = resolveLibraryGroupedRowValueMaxWidthDp(availableWidthDp, fontScale).dp,
    )
}

@Composable
internal fun GroupedRowIcon(
    glyph: RavenMorphGlyph,
    iconTint: Color,
    iconContainerColor: Color,
    springPreset: MorphSpringPreset,
    burstTrigger: Any?,
    burstColor: Color,
    enabled: Boolean,
    iconScaleState: State<Float>,
    badgeSize: Dp,
    iconSize: Dp,
) {
    val colors = LocalRavenColors.current
    Box(
        modifier = Modifier
            .size(badgeSize)
            .graphicsLayer {
                val s = iconScaleState.value
                scaleX = s
                scaleY = s
            }
            .then(
                if (burstTrigger != null) {
                    Modifier.ravenBurstFeedback(
                        trigger = burstTrigger,
                        burstColor = burstColor,
                        enabled = enabled,
                    )
                } else {
                    Modifier
                },
            )
            .clip(RavenShapes.ControlShape)
            .background(iconContainerColor)
            .border(
                width = 0.5.dp,
                brush = Brush.verticalGradient(
                    colors = listOf(colors.lightRimTop, colors.hairline),
                ),
                shape = RavenShapes.ControlShape,
            ),
        contentAlignment = Alignment.Center,
    ) {
        RavenMorphIcon(
            glyph = glyph,
            tint = if (enabled) iconTint else colors.inkTertiary,
            size = iconSize,
            springPreset = springPreset,
        )
    }
}

@Composable
internal fun RowScope.GroupedRowLabels(
    title: String,
    subtitle: String?,
    subtitleMaxLines: Int,
    value: String?,
    enabled: Boolean,
    maxValueWidth: Dp,
    stackValue: Boolean,
) {
    val colors = LocalRavenColors.current
    Column(
        modifier = Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
            color = if (enabled) colors.inkPrimary else colors.inkTertiary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (!subtitle.isNullOrBlank()) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = if (enabled) colors.inkSecondary else colors.inkTertiary,
                maxLines = subtitleMaxLines,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (stackValue && value != null && value.isNotBlank()) {
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium.tabular(),
                color = colors.inkSecondary,
                maxLines = 2,
            )
        }
    }

    if (!stackValue && value != null && value.isNotBlank()) {
        Spacer(modifier = Modifier.width(10.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium.tabular(),
            color = colors.inkSecondary,
            maxLines = 2,
            modifier = Modifier.widthIn(max = maxValueWidth),
        )
    }
}

/** 交互态快照：按压 / 悬停 / 聚焦反馈与点击修饰符。 */
@Immutable
private data class LibraryMorphRowInteraction(
    val interactionSource: MutableInteractionSource,
    val backdropColor: Color,
    val iconScale: State<Float>,
    val clickModifier: Modifier,
)

@Composable
private fun resolveLibraryMorphRowInteraction(
    enabled: Boolean,
    onClick: (() -> Unit)?,
): LibraryMorphRowInteraction {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val feedback = LocalRavenFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val hovered by interactionSource.collectIsHoveredAsState()
    val focused by interactionSource.collectIsFocusedAsState()
    val backdropColor by animateColorAsState(
        targetValue = when {
            !enabled || onClick == null -> Color.Transparent
            pressed -> colors.surface2.copy(alpha = 0.72f)
            hovered || focused -> colors.surface2.copy(alpha = 0.42f)
            else -> Color.Transparent
        },
        animationSpec = RavenMotion.chipColorTween(motionReduced, RavenMotion.MICRO_TRANSITION_DURATION_MS),
        label = "libraryMorphGroupedRowPressHighlight",
    )
    val iconScale = animateFloatAsState(
        targetValue = if (pressed && enabled && onClick != null) 1.08f else 1.0f,
        animationSpec = if (motionReduced) snap() else RavenMotion.responsiveSpringSpec(),
        label = "libraryMorphGroupedRowIconScale",
    )
    val clickModifier = if (onClick != null) {
        Modifier.clickable(
            interactionSource = interactionSource,
            indication = null,
            enabled = enabled,
            role = Role.Button,
            onClick = {
                feedback.perform(RavenFeedbackEffect.TAP)
                onClick()
            },
        )
    } else {
        Modifier
    }
    return LibraryMorphRowInteraction(interactionSource, backdropColor, iconScale, clickModifier)
}
/**
 * Inset grouped list row mirroring `RavenGroupedRow` with a leading [RavenMorphIcon] badge and
 * optional [burstTrigger] radial feedback on state transitions.
 *
 * The numeric readout follows DESIGN_SYSTEM v3.2 §3: font-scale aware `maxValueWidth`, stacking to
 * the label column on 320dp x 200% font, and never an ellipsis truncation of a number or timestamp.
 */
@Composable
internal fun LibraryMorphGroupedRow(
    title: String,
    glyph: RavenMorphGlyph,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    subtitleMaxLines: Int = 2,
    value: String? = null,
    iconTint: Color = LocalRavenColors.current.inkPrimary,
    iconContainerColor: Color = LocalRavenColors.current.surface2,
    springPreset: MorphSpringPreset = MorphSpringPreset.SNAPPY,
    burstTrigger: Any? = null,
    burstColor: Color = LocalRavenColors.current.crimson,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
) {
    val colors = LocalRavenColors.current
    val interaction = resolveLibraryMorphRowInteraction(enabled = enabled, onClick = onClick)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .background(interaction.backdropColor)
            .ravenInteractiveLight(
                interactionSource = interaction.interactionSource,
                shape = RectangleShape,
                enabled = enabled && onClick != null,
                glowColor = colors.interactiveGlow,
                highlightAlpha = 0.04f,
            )
            .then(interaction.clickModifier),
    ) {
        val availableWidthDp = maxWidth.value
        val fontScale = LocalDensity.current.fontScale
        val metrics = resolveLibraryGroupedRowMetrics(availableWidthDp, fontScale)
        val stackValue = value != null && value.isNotBlank() &&
            shouldStackLibraryGroupedRowValue(value, availableWidthDp, fontScale)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = metrics.horizontalPadding, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GroupedRowIcon(
                glyph, iconTint, iconContainerColor, springPreset, burstTrigger, burstColor, enabled,
                interaction.iconScale, metrics.iconBadgeSize, metrics.iconSize,
            )
            Spacer(modifier = Modifier.width(12.dp))

            GroupedRowLabels(
                title, subtitle, subtitleMaxLines, value, enabled, metrics.maxValueWidth, stackValue,
            )
        }
    }
}
