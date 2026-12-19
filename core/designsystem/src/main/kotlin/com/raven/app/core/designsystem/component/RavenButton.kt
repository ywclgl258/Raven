package com.raven.app.core.designsystem.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenElevationLevel
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.ravenElevation
import com.raven.app.core.designsystem.theme.ravenSpringPress
import kotlinx.coroutines.delay

internal const val RAVEN_BUTTON_CANCEL_LOADING_DELAY_MS: Long = 10_000L

/**
 * Canonical Raven Design System v3.1 button supporting the 2-axis `emphasis × tone` matrix,
 * width-locked loading with optional `> 10s` cancel affordance, toggle `selected` semantics,
 * automatic `DeleteOutline` colorblind redundancy on [RavenButtonTone.Danger], and dual-channel
 * [ravenFocusRing] + 6% container highlight.
 */
@Composable
fun RavenButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    emphasis: RavenButtonEmphasis = RavenButtonEmphasis.High,
    tone: RavenButtonTone = RavenButtonTone.Brand,
    size: RavenButtonSize = RavenButtonSize.Medium,
    config: RavenButtonConfig = RavenButtonConfig(),
    content: (@Composable RowScope.() -> Unit)? = null,
) {
    var showCancelLoading by remember { mutableStateOf(false) }
    LaunchedEffect(config.loading, config.onCancelLoading) {
        showCancelLoading = false
        if (config.loading && config.onCancelLoading != null) {
            delay(RAVEN_BUTTON_CANCEL_LOADING_DELAY_MS)
            showCancelLoading = true
        }
    }

    if (showCancelLoading && config.onCancelLoading != null) {
        Row(
            modifier = modifier,
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RavenButtonCore(text, onClick, Modifier, emphasis, tone, size, config, content)
            RavenButtonCore(
                text = "取消",
                onClick = config.onCancelLoading,
                modifier = Modifier,
                emphasis = RavenButtonEmphasis.Low,
                tone = RavenButtonTone.Neutral,
                size = RavenButtonSize.Small,
                config = RavenButtonConfig(),
                content = null,
            )
        }
    } else {
        RavenButtonCore(text, onClick, modifier, emphasis, tone, size, config, content)
    }
}

@Composable
private fun RavenButtonCore(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier,
    emphasis: RavenButtonEmphasis,
    tone: RavenButtonTone,
    size: RavenButtonSize,
    config: RavenButtonConfig,
    content: (@Composable RowScope.() -> Unit)?,
) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    val motionReduced = LocalMotionReduced.current
    val reduceTransparency = LocalReduceTransparency.current
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isFocused by interactionSource.collectIsFocusedAsState()
    val interactive = config.enabled && !config.loading
    val palette = resolveRavenButtonResolvedPalette(emphasis, tone, config, colors)
    val containerColor by animateColorAsState(
        targetValue = if (interactive && (isHovered || isFocused)) palette.hoverContainerColor else palette.containerColor,
        animationSpec = if (motionReduced) {
            snap()
        } else {
            tween(RavenMotion.CHIP_TRANSITION_DURATION_MS, easing = RavenMotion.HarmonyDecelerationEasing)
        },
        label = "ravenButtonContainer",
    )
    val resolvedLeadingIcon = config.leadingIcon
        ?: if (tone == RavenButtonTone.Danger) RavenIcons.Outlined.DeleteOutline else null
    val lockedWidthModifier = Modifier.lockLoadingWidth(config.loading)

    Button(
        onClick = { feedback.perform(RavenFeedbackEffect.TAP); onClick() },
        enabled = interactive,
        interactionSource = interactionSource,
        shape = config.shape,
        elevation = null,
        border = resolveRavenButtonBorder(emphasis, tone, palette, interactive, reduceTransparency, colors),
        contentPadding = config.contentPadding ?: defaultRavenButtonPadding(emphasis, size),
        colors = ButtonDefaults.buttonColors(
            containerColor = containerColor,
            contentColor = palette.contentColor,
            disabledContainerColor = palette.disabledContainerColor,
            disabledContentColor = palette.disabledContentColor,
        ),
        modifier = Modifier
            .ravenButtonTouchGuard(modifier, size.minHeight)
            .then(lockedWidthModifier)
            .highEmphasisButtonLift(emphasis, interactive)
            .ravenFocusRing(focused = isFocused && interactive, shape = config.shape, enabled = interactive)
            .semantics {
                if (config.loading) contentDescription = "$text，加载中"
                config.selected?.let { role = Role.Checkbox; selected = it }
            }
            .ravenSpringPress(interactionSource = interactionSource, enabled = interactive)
            .ravenButtonLiquidSheen(emphasis, tone, config.shape, interactionSource, interactive, reduceTransparency),
    ) {
        if (content != null) {
            content()
        } else {
            RavenButtonContent(
                text = text,
                loading = config.loading,
                loadingText = config.loadingText,
                success = false,
                leadingIcon = resolvedLeadingIcon,
                trailingIcon = config.trailingIcon,
                iconSize = size.iconSize,
                indicatorColor = palette.contentColor,
                fontWeight = palette.fontWeight,
                maxLines = config.maxLines,
            )
        }
    }
}

@Composable
private fun Modifier.highEmphasisButtonLift(emphasis: RavenButtonEmphasis, interactive: Boolean): Modifier =
    when {
        !interactive || emphasis == RavenButtonEmphasis.Low -> this
        emphasis == RavenButtonEmphasis.High -> ravenElevation(RavenElevationLevel.Control, cornerRadius = 26.dp)
        else -> ravenElevation(RavenElevationLevel.Content, cornerRadius = 26.dp)
    }

@Composable
private fun Modifier.ravenButtonLiquidSheen(
    emphasis: RavenButtonEmphasis,
    tone: RavenButtonTone,
    shape: Shape,
    interactionSource: InteractionSource,
    interactive: Boolean,
    reduceTransparency: Boolean,
): Modifier {
    if (reduceTransparency || emphasis == RavenButtonEmphasis.Low) return this
    val motionReduced = LocalMotionReduced.current
    val pressed by interactionSource.collectIsPressedAsState()
    var pressPos by remember { mutableStateOf(Offset.Unspecified) }
    LaunchedEffect(interactionSource) {
        interactionSource.interactions.collect { if (it is PressInteraction.Press) pressPos = it.pressPosition }
    }
    val glowProgress by animateFloatAsState(
        targetValue = if (interactive && pressed) 1f else 0f,
        animationSpec = if (motionReduced) snap() else spring(dampingRatio = 0.72f, stiffness = 560f),
        label = "ravenButtonPressGlow",
    )
    val topSheenAlpha = when {
        emphasis == RavenButtonEmphasis.High && tone == RavenButtonTone.Inverse -> 0.22f
        emphasis == RavenButtonEmphasis.High -> 0.16f
        else -> 0.075f
    }
    return this.clip(shape).drawWithContent {
        drawContent()
        drawRect(
            brush = Brush.verticalGradient(
                0f to Color.White.copy(alpha = topSheenAlpha),
                0.38f to Color.Transparent,
                0.82f to Color.Transparent,
                1f to Color.White.copy(alpha = topSheenAlpha * 0.32f),
            ),
        )
        if (glowProgress > 0.005f) {
            val center = if (pressPos != Offset.Unspecified) pressPos else Offset(size.width * 0.5f, size.height * 0.5f)
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(Color.White.copy(alpha = 0.24f * glowProgress), Color.Transparent),
                    center = center,
                    radius = maxOf(size.width, size.height).coerceAtLeast(1f) * 0.85f,
                ),
                blendMode = BlendMode.Plus,
            )
        }
    }
}

private fun defaultRavenButtonPadding(emphasis: RavenButtonEmphasis, size: RavenButtonSize): PaddingValues {
    val horizontal = if (emphasis == RavenButtonEmphasis.Low) {
        (size.horizontalPadding - 4.dp).coerceAtLeast(12.dp)
    } else {
        size.horizontalPadding
    }
    return PaddingValues(horizontal = horizontal, vertical = size.verticalPadding)
}

private fun resolveRavenButtonBorder(
    emphasis: RavenButtonEmphasis,
    tone: RavenButtonTone,
    palette: RavenButtonPalette,
    interactive: Boolean,
    reduceTransparency: Boolean,
    colors: RavenExtendedColors,
): BorderStroke? {
    if (!interactive) {
        return if (emphasis == RavenButtonEmphasis.Low) null else BorderStroke(0.5.dp, colors.hairline)
    }
    val explicitBorder = palette.borderColor
    if (explicitBorder != null) {
        if (!reduceTransparency && emphasis == RavenButtonEmphasis.Medium) {
            val top = Color.White.copy(alpha = 0.22f)
            return BorderStroke(0.6.dp, Brush.linearGradient(listOf(top, explicitBorder, explicitBorder.copy(alpha = 0.55f))))
        }
        return BorderStroke(0.55.dp, explicitBorder)
    }
    if (emphasis == RavenButtonEmphasis.High && !reduceTransparency) {
        val top = if (tone == RavenButtonTone.Inverse) Color.White.copy(alpha = 0.52f) else Color.White.copy(alpha = 0.36f)
        val bottom = if (tone == RavenButtonTone.Inverse) Color.White.copy(alpha = 0.18f) else Color.White.copy(alpha = 0.14f)
        return BorderStroke(
            0.65.dp,
            Brush.linearGradient(listOf(top, Color.White.copy(alpha = 0.06f), bottom)),
        )
    }
    return null
}
