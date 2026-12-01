package com.raven.app.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenMorphIcon
import com.raven.app.core.designsystem.component.RavenSearchField
import com.raven.app.core.designsystem.component.computeExpandingSearchWidthPx
import com.raven.app.core.designsystem.component.ravenSquashPress
import com.raven.app.core.designsystem.motion.MorphSpringPreset
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress

@Composable
internal fun InlineSearchCancel(
    effectiveExpanded: Boolean,
    onCancelClick: () -> Unit,
    motionReduced: Boolean,
    layoutDirection: LayoutDirection,
    cancelFraction: Float,
) {
    val colors = LocalRavenColors.current
    val cancelInteraction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .graphicsLayer {
                alpha = cancelFraction
                if (!motionReduced) {
                    val sign = if (layoutDirection == LayoutDirection.Rtl) -1f else 1f
                    translationX = sign * (1f - cancelFraction) * 8.dp.toPx()
                }
            }
            .clip(RavenShapes.PillShape)
            .ravenSpringPress(interactionSource = cancelInteraction)
            .clickable(
                enabled = effectiveExpanded,
                interactionSource = cancelInteraction,
                indication = null,
                role = Role.Button,
                onClick = onCancelClick,
            )
            .semantics { contentDescription = "取消搜索" }
            .padding(horizontal = 8.dp)
            .testTag("inline_search_cancel"),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "取消",
            style = MaterialTheme.typography.labelLarge,
            color = colors.crimson,
            maxLines = 1,
        )
    }
}

/** Expanded-state search field + 「取消」 row of [LibraryExpandableInlineSearchRow]. */
@Composable
internal fun InlineSearchExpandedRow(
    query: String,
    onQueryChange: (String) -> Unit,
    placeholder: String,
    effectiveExpanded: Boolean,
    expandProgress: () -> Float,
    searchFocusRequester: FocusRequester,
    onSearch: (String) -> Unit,
    onCollapse: () -> Unit,
    onCancelClick: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val layoutDirection = LocalLayoutDirection.current
    val cancelFraction = ((expandProgress() - 0.15f) / 0.85f).coerceIn(0f, 1f)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (!effectiveExpanded) Modifier.clearAndSetSemantics {} else Modifier),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .layout { measurable, constraints ->
                    val collapsedPx = 48.dp.roundToPx().coerceAtMost(constraints.maxWidth)
                    val widthPx = computeExpandingSearchWidthPx(
                        progress = expandProgress(),
                        collapsedWidthPx = collapsedPx,
                        expandedWidthPx = constraints.maxWidth,
                    )
                    val placeable = measurable.measure(
                        constraints.copy(minWidth = widthPx, maxWidth = widthPx),
                    )
                    layout(constraints.maxWidth, placeable.height) {
                        placeable.placeRelative(
                            x = constraints.maxWidth - widthPx,
                            y = 0,
                        )
                    }
                },
        ) {
            RavenSearchField(
                query = query,
                onQueryChange = onQueryChange,
                placeholder = placeholder,
                onSearch = onSearch,
                focusRequester = searchFocusRequester,
                modifier = Modifier
                    .fillMaxWidth()
                    .onPreviewKeyEvent { keyEvent ->
                        if (
                            keyEvent.type == KeyEventType.KeyUp &&
                            keyEvent.key == Key.Escape &&
                            query.isEmpty()
                        ) {
                            onCollapse()
                            true
                        } else {
                            false
                        }
                    },
            )
        }

        InlineSearchCancel(
            effectiveExpanded, onCancelClick, motionReduced, layoutDirection, cancelFraction,
        )
    }
}

/** Collapsed-state search icon button of [LibraryExpandableInlineSearchRow]. */
@Composable
internal fun InlineSearchToggleButton(
    query: String,
    enabled: Boolean,
    searchButtonContainer: Boolean,
    searchButtonTestTag: String,
    onClick: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val searchBtnInteraction = remember { MutableInteractionSource() }
    IconButton(
        onClick = onClick,
        enabled = enabled,
        interactionSource = searchBtnInteraction,
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .then(
                if (searchButtonContainer) {
                    Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(
                            if (query.isNotBlank()) colors.crimson.copy(alpha = 0.16f) else colors.surface2,
                        )
                        .border(0.5.dp, colors.hairline, CircleShape)
                } else {
                    Modifier
                },
            )
            .ravenSquashPress(interactionSource = searchBtnInteraction)
            .testTag(searchButtonTestTag),
    ) {
        Box(contentAlignment = Alignment.Center) {
            RavenMorphIcon(
                glyph = RavenMorphIcons.SearchOutline,
                tint = if (query.isNotBlank()) colors.crimson else colors.inkPrimary,
                size = 20.dp,
                strokeWidth = 1.9.dp,
                springPreset = MorphSpringPreset.SNAPPY,
                contentDescription = "搜索",
            )
            if (query.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(colors.crimson),
                )
            }
        }
    }
}
