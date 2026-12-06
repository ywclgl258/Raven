package com.raven.app.core.designsystem.component

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenInteractiveLight

// -----------------------------------------------------------------------------
// RavenTextField
// -----------------------------------------------------------------------------

/**
 * Unified Dark Obsidian precision text field replacing raw Material 3 `OutlinedTextField`
 * across dialogs, sheets, and settings forms.
 *
 * Enforces `Surface1` recessed obsidian container, `RavenShapes.ControlShape` (`12dp`),
 * Raven Crimson focus ring & cursor, and crisp `ControlStroke` / `Error` borders.
 */
@Composable
fun RavenTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    textStyle: TextStyle = MaterialTheme.typography.bodyMedium,
    label: (@Composable () -> Unit)? = null,
    placeholder: (@Composable () -> Unit)? = null,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    supportingText: (@Composable () -> Unit)? = null,
    isError: Boolean = false,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    singleLine: Boolean = false,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    minLines: Int = 1,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
    shape: Shape = RavenShapes.ControlShape,
    containerColor: Color = LocalRavenColors.current.surface1,
) {
    val colors = LocalRavenColors.current
    val resolvedFieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = colors.inkPrimary,
        unfocusedTextColor = colors.inkPrimary,
        disabledTextColor = colors.inkQuaternary,
        errorTextColor = colors.inkPrimary,
        focusedContainerColor = containerColor,
        unfocusedContainerColor = containerColor,
        disabledContainerColor = colors.surface1.copy(alpha = 0.65f),
        errorContainerColor = containerColor,
        cursorColor = colors.crimson,
        errorCursorColor = colors.error,
        focusedBorderColor = colors.crimson,
        unfocusedBorderColor = colors.controlStroke,
        disabledBorderColor = colors.hairline,
        errorBorderColor = colors.error,
        focusedLabelColor = colors.crimson,
        unfocusedLabelColor = colors.inkSecondary,
        disabledLabelColor = colors.inkQuaternary,
        errorLabelColor = colors.error,
        focusedPlaceholderColor = colors.inkQuaternary,
        unfocusedPlaceholderColor = colors.inkQuaternary,
        disabledPlaceholderColor = colors.inkQuaternary.copy(alpha = 0.7f),
        focusedLeadingIconColor = colors.crimson,
        unfocusedLeadingIconColor = colors.inkSecondary,
        disabledLeadingIconColor = colors.inkQuaternary,
        focusedTrailingIconColor = colors.inkPrimary,
        unfocusedTrailingIconColor = colors.inkSecondary,
        disabledTrailingIconColor = colors.inkQuaternary,
        focusedSupportingTextColor = colors.inkSecondary,
        unfocusedSupportingTextColor = colors.inkTertiary,
        disabledSupportingTextColor = colors.inkQuaternary,
        errorSupportingTextColor = colors.error,
    )

    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        enabled = enabled,
        readOnly = readOnly,
        textStyle = textStyle,
        label = label,
        placeholder = placeholder,
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        supportingText = supportingText,
        isError = isError,
        visualTransformation = visualTransformation,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        singleLine = singleLine,
        maxLines = maxLines,
        minLines = minLines,
        interactionSource = interactionSource,
        shape = shape,
        colors = resolvedFieldColors,
    )
}

// -----------------------------------------------------------------------------
// RavenPullToRefreshBox
// -----------------------------------------------------------------------------

private val PullOrbSize = 40.dp
private val PullIndicatorSpinnerSize = 20.dp
private val PullOrbTravelDistance = 64.dp

/**
 * Pure-Kotlin helper normalizing pull-to-refresh distance fraction into `0f..0.92f` for the
 * Raven obsidian pull orb arc before release.
 */
internal fun computePullRefreshArcFraction(distanceFraction: Float): Float {
    if (!distanceFraction.isFinite()) return 0f
    return (distanceFraction * 0.85f).coerceIn(0f, 0.92f)
}

/**
 * Pure-Kotlin rubber-band travel fraction for the Raven obsidian pull orb (`0f..1.25f`).
 */
internal fun computePullRefreshOrbTravel(distanceFraction: Float, isRefreshing: Boolean): Float {
    if (isRefreshing) return 1f
    if (!distanceFraction.isFinite() || distanceFraction <= 0f) return 0f
    return if (distanceFraction <= 1f) {
        distanceFraction
    } else {
        (1f + (distanceFraction - 1f) * 0.35f).coerceAtMost(1.25f)
    }
}

/**
 * Raven-styled pull-to-refresh container replacing raw Material 3 `PullToRefreshBox` +
 * `PullToRefreshDefaults.Indicator`.
 *
 * Uses a floating obsidian orb with vertical specular rim and [RavenCircularProgress]
 * (determinate pull arc transitioning smoothly into indeterminate Raven optical aperture).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RavenPullToRefreshBox(
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    state: PullToRefreshState = rememberPullToRefreshState(),
    contentAlignment: Alignment = Alignment.TopStart,
    applyStatusBarsPadding: Boolean = false,
    indicatorTopPadding: Dp = 0.dp,
    content: @Composable BoxScope.() -> Unit,
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val reduceTransparency = LocalReduceTransparency.current
    val orbBorderBrush = remember(colors.lightRimTop, colors.hairline) {
        Brush.verticalGradient(colors = listOf(colors.lightRimTop, colors.hairline))
    }

    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        modifier = modifier,
        state = state,
        contentAlignment = contentAlignment,
        indicator = {
            val isVisible = isRefreshing || state.distanceFraction > 0.01f
            if (isVisible) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .then(if (applyStatusBarsPadding) Modifier.statusBarsPadding() else Modifier)
                        .padding(top = indicatorTopPadding)
                        .graphicsLayer {
                            val travel = computePullRefreshOrbTravel(state.distanceFraction, isRefreshing)
                            val reveal = travel.coerceIn(0f, 1f)
                            val orbSizePx = PullOrbSize.toPx()
                            val maxTravelPx = PullOrbTravelDistance.toPx()
                            translationY = -orbSizePx + (maxTravelPx * travel)
                            alpha = reveal
                            val s = 0.68f + 0.32f * reveal
                            scaleX = s
                            scaleY = s
                            shadowElevation = 10.dp.toPx() * reveal
                            shape = CircleShape
                            clip = true
                        }
                        .size(PullOrbSize)
                        .clip(CircleShape)
                        .background(
                            if (reduceTransparency) {
                                colors.frostedFallbackScrim
                            } else {
                                colors.surface2.copy(alpha = 0.94f)
                            },
                        )
                        .border(
                            width = 0.75.dp,
                            brush = orbBorderBrush,
                            shape = CircleShape,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    AnimatedContent(
                        targetState = isRefreshing,
                        transitionSpec = {
                            val dur = if (motionReduced) 0 else RavenMotion.CHIP_TRANSITION_DURATION_MS
                            fadeIn(tween(dur)) togetherWith fadeOut(tween(dur))
                        },
                        label = "ravenPullToRefreshOrb",
                    ) { refreshing ->
                        if (refreshing) {
                            RavenCircularProgress(
                                color = colors.crimson,
                                trackColor = colors.surface3,
                                strokeWidth = 2.2.dp,
                                modifier = Modifier.size(PullIndicatorSpinnerSize),
                            )
                        } else {
                            RavenCircularProgress(
                                progress = { computePullRefreshArcFraction(state.distanceFraction) },
                                color = colors.crimson,
                                trackColor = colors.surface3,
                                strokeWidth = 2.2.dp,
                                modifier = Modifier.size(PullIndicatorSpinnerSize),
                            )
                        }
                    }
                }
            }
        },
        content = content,
    )
}

// -----------------------------------------------------------------------------
// RavenDropdownMenu & RavenDropdownMenuItem
// -----------------------------------------------------------------------------

/**
 * Raven Dark Obsidian floating popup menu (`Surface2`, `16dp` corners, `0.75dp` optical rim,
 * zero M3 tonal tint) replacing raw Material 3 `DropdownMenu`.
 */
@Composable
fun RavenDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    offset: DpOffset = DpOffset(0.dp, 4.dp),
    properties: PopupProperties = PopupProperties(focusable = true),
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = LocalRavenColors.current
    val reduceTransparency = LocalReduceTransparency.current
    val containerColor = if (reduceTransparency) colors.frostedFallbackScrim else colors.surface2
    val borderStroke = BorderStroke(
        width = 0.75.dp,
        brush = Brush.verticalGradient(
            colors = listOf(colors.lightRimTop, colors.lightRimBottom),
        ),
    )

    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        offset = offset,
        properties = properties,
        shape = RavenShapes.CardShape,
        containerColor = containerColor,
        tonalElevation = 0.dp,
        shadowElevation = 12.dp,
        border = borderStroke,
        content = content,
    )
}

/**
 * Tactile, `>= 48dp` menu action row for [RavenDropdownMenu] with pointer-origin interactive
 * light, destructive styling, and [LocalRavenFeedback] haptic dispatch.
 */
@Composable
fun RavenDropdownMenuItem(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
    iconTint: Color = Color.Unspecified,
    destructive: Boolean = false,
    enabled: Boolean = true,
    trailingContent: (@Composable () -> Unit)? = null,
) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    val interactionSource = remember { MutableInteractionSource() }

    val resolvedTextColor = when {
        !enabled -> colors.inkQuaternary
        destructive -> colors.error
        else -> colors.inkPrimary
    }
    val resolvedIconTint = when {
        !enabled -> colors.inkQuaternary
        iconTint != Color.Unspecified -> iconTint
        destructive -> colors.error
        else -> colors.inkSecondary
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minWidth = 176.dp, minHeight = 48.dp)
            .ravenInteractiveLight(
                interactionSource = interactionSource,
                shape = RavenShapes.SmallShape,
                enabled = enabled,
                glowColor = colors.interactiveGlow,
                highlightAlpha = 0.05f,
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = {
                    feedback.perform(RavenFeedbackEffect.TAP)
                    onClick()
                },
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = resolvedIconTint,
                modifier = Modifier.size(20.dp),
            )
        }
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontWeight = if (destructive) FontWeight.Medium else FontWeight.Normal,
            ),
            color = resolvedTextColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (trailingContent != null) {
            trailingContent()
        }
    }
}
