package com.raven.app.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.motion.MorphSpringPreset
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress

/** Resting chrome of [RavenExpandableSearchTopBar]: navigation icon, title slot, actions and search trigger. */
@Composable
internal fun ExpandableSearchRestingRow(
    expandProgress: () -> Float,
    searchExpanded: Boolean,
    searchQuery: String,
    onSearchExpandedChange: (Boolean) -> Unit,
    searchButtonTestTag: String,
    navigationIcon: (@Composable () -> Unit)?,
    actions: @Composable RowScope.() -> Unit,
    titleSlot: @Composable () -> Unit,
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val layoutDirection = LocalLayoutDirection.current

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                val p = expandProgress()
                alpha = (1f - p * 2.2f).coerceIn(0f, 1f)
                if (!motionReduced) {
                    val sign = if (layoutDirection == LayoutDirection.Rtl) 1f else -1f
                    translationX = sign * p * 12.dp.toPx()
                }
            }
            .then(if (searchExpanded) Modifier.clearAndSetSemantics {} else Modifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (navigationIcon != null) {
            navigationIcon()
            Spacer(modifier = Modifier.width(4.dp))
        }
        Box(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 4.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            titleSlot()
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            actions()
            RavenIconButton(
                onClick = { onSearchExpandedChange(true) },
                enabled = !searchExpanded,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag(searchButtonTestTag),
                contentDescription = "搜索",
            ) {
                Box(contentAlignment = Alignment.Center) {
                    RavenMorphIcon(
                        glyph = RavenMorphIcons.SearchOutline,
                        tint = if (searchQuery.isNotBlank()) colors.crimson else colors.inkPrimary,
                        size = 21.dp,
                        strokeWidth = 1.9.dp,
                        springPreset = MorphSpringPreset.SNAPPY,
                        contentDescription = null,
                    )
                    if (searchQuery.isNotBlank()) {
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
    }
}

/** Expanded chrome of [RavenExpandableSearchTopBar]: right-anchored search pill plus the 「取消」 action. */
@Composable
internal fun ExpandableSearchActiveRow(
    expandProgress: () -> Float,
    searchExpanded: Boolean,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    searchPlaceholder: String,
    onSearch: ((String) -> Unit)?,
    searchFocusRequester: FocusRequester,
    collapseSearch: () -> Unit,
) {
    val keyboardController = LocalSoftwareKeyboardController.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (!searchExpanded) Modifier.clearAndSetSemantics {} else Modifier),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        ExpandableSearchFieldPill(
            expandProgress = expandProgress,
            searchQuery = searchQuery,
            onSearchQueryChange = onSearchQueryChange,
            searchPlaceholder = searchPlaceholder,
            onSearch = onSearch,
            searchFocusRequester = searchFocusRequester,
            keyboardController = keyboardController,
            collapseSearch = collapseSearch,
        )
        ExpandableSearchCancelButton(
            searchExpanded = searchExpanded,
            expandProgress = expandProgress,
            collapseSearch = collapseSearch,
        )
    }
}


@Composable
private fun ExpandableSearchCancelButton(
    searchExpanded: Boolean,
    expandProgress: () -> Float,
    collapseSearch: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val layoutDirection = LocalLayoutDirection.current
    val feedback = LocalRavenFeedback.current
    val cancelInteraction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .graphicsLayer {
                val cancelFraction = ((expandProgress() - 0.15f) / 0.85f).coerceIn(0f, 1f)
                alpha = cancelFraction
                if (!motionReduced) {
                    val sign = if (layoutDirection == LayoutDirection.Rtl) -1f else 1f
                    translationX = sign * (1f - cancelFraction) * 8.dp.toPx()
                }
            }
            .clip(RavenShapes.PillShape)
            .ravenSpringPress(interactionSource = cancelInteraction)
            .clickable(
                enabled = searchExpanded,
                interactionSource = cancelInteraction,
                indication = null,
                role = Role.Button,
                onClick = {
                    feedback.perform(RavenFeedbackEffect.TAP)
                    collapseSearch()
                },
            )
            .semantics { contentDescription = "取消搜索" }
            .padding(horizontal = 8.dp)
            .testTag("topbar_search_cancel"),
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
