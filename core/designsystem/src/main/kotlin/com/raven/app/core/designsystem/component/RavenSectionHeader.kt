package com.raven.app.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenSpacing
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.designsystem.theme.rememberRavenInterpolatedTextStyle
import com.raven.app.core.designsystem.theme.rememberRavenVariableFontFamily
import com.raven.app.core.designsystem.theme.tabular

/**
 * Refined section header with optical variable-font title morphing ([collapseFraction]),
 * tabular-numeral subtitle, and a guaranteed `>= 48dp` tactile "查看全部" action.
 */
@Composable
fun RavenSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    actionLabel: String? = null,
    onActionClick: (() -> Unit)? = null,
    collapseFraction: Float = 0f,
    showActionChevron: Boolean = true,
    horizontalPadding: Dp = RavenSpacing.ScreenHorizontal,
    actionEnabled: Boolean = true,
) {
    val colors = LocalRavenColors.current
    val clampedCollapse = if (collapseFraction.isFinite()) collapseFraction.coerceIn(0f, 1f) else 0f
    val titleStyle = rememberRavenInterpolatedTextStyle(
        restStyle = MaterialTheme.typography.titleLarge,
        emphasizedStyle = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
        fraction = clampedCollapse,
        restWidth = 100f,
        emphasizedWidth = 98f,
    )
    val actionBaseStyle = MaterialTheme.typography.labelLarge.tabular()
    val actionFontFamily = rememberRavenVariableFontFamily(
        weight = (actionBaseStyle.fontWeight ?: FontWeight.Medium).weight,
        opticalSizeSp = if (actionBaseStyle.fontSize.isSp) actionBaseStyle.fontSize.value else null,
    )
    val actionStyle = remember(actionBaseStyle, actionFontFamily) {
        actionBaseStyle.copy(fontFamily = actionFontFamily)
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalPadding),
        horizontalArrangement = Arrangement.spacedBy(RavenSpacing.Inline),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = titleStyle,
                color = colors.inkPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall.tabular(),
                    color = colors.inkSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (onActionClick != null) {
            SectionHeaderAction(
                actionLabel = actionLabel,
                onActionClick = onActionClick,
                actionStyle = actionStyle,
                showChevron = showActionChevron,
                enabled = actionEnabled,
            )
        }
    }
}

@Composable
private fun SectionHeaderAction(
    actionLabel: String?,
    onActionClick: () -> Unit,
    actionStyle: TextStyle,
    showChevron: Boolean,
    enabled: Boolean,
) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    val actionInteraction = remember { MutableInteractionSource() }
    TextButton(
        enabled = enabled,
        onClick = {
            feedback.perform(RavenFeedbackEffect.TAP)
            onActionClick()
        },
        interactionSource = actionInteraction,
        contentPadding = PaddingValues(horizontal = RavenSpacing.Tight, vertical = RavenSpacing.Inline),
        colors = ButtonDefaults.textButtonColors(contentColor = colors.inkSecondary, disabledContentColor = colors.inkTertiary),
        modifier = Modifier
            .heightIn(min = 48.dp)
            .ravenSpringPress(interactionSource = actionInteraction, enabled = enabled),
    ) {
        Text(
            text = actionLabel ?: "查看全部",
            style = actionStyle,
            maxLines = 1,
        )
        if (showChevron) {
            Spacer(modifier = Modifier.width(2.dp))
            Icon(
                imageVector = RavenIcons.AutoMirrored.KeyboardArrowRight,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/**
 * Cinema horizontal shelf combining an optional [RavenSectionHeader] with a padded [LazyRow]
 * and subtle Edge-to-Edge scroll edge feathers when transparency is enabled.
 */
@Composable
fun RavenHorizontalShelf(
    modifier: Modifier = Modifier,
    title: String? = null,
    subtitle: String? = null,
    actionLabel: String? = null,
    onActionClick: (() -> Unit)? = null,
    state: LazyListState = rememberLazyListState(),
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp),
    itemSpacing: Dp = 12.dp,
    content: LazyListScope.() -> Unit,
) {
    val colors = LocalRavenColors.current
    val showFeather = shouldRenderEdgeToEdgeFeather(reduceTransparency = LocalReduceTransparency.current)
    val startEdgeFeather = remember(colors.canvas) {
        Brush.horizontalGradient(colors = listOf(colors.canvas.copy(alpha = 0.48f), Color.Transparent))
    }
    val endEdgeFeather = remember(colors.canvas) {
        Brush.horizontalGradient(colors = listOf(Color.Transparent, colors.canvas.copy(alpha = 0.48f)))
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(RavenSpacing.Item),
    ) {
        if (!title.isNullOrBlank()) {
            RavenSectionHeader(
                title = title,
                subtitle = subtitle,
                actionLabel = actionLabel,
                onActionClick = onActionClick,
            )
        }
        Box(modifier = Modifier.fillMaxWidth()) {
            LazyRow(
                state = state,
                contentPadding = contentPadding,
                horizontalArrangement = Arrangement.spacedBy(itemSpacing),
                content = content,
            )
            if (showFeather && state.canScrollBackward) {
                Box(modifier = Modifier.matchParentSize()) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .width(RAVEN_EDGE_FEATHER_HEIGHT_DP.dp)
                            .fillMaxHeight()
                            .background(startEdgeFeather),
                    )
                }
            }
            if (showFeather && state.canScrollForward) {
                Box(modifier = Modifier.matchParentSize()) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .width(RAVEN_EDGE_FEATHER_HEIGHT_DP.dp)
                            .fillMaxHeight()
                            .background(endEdgeFeather),
                    )
                }
            }
        }
    }
}
