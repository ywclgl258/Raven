package com.raven.app.feature.library

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenSearchField
import com.raven.app.core.designsystem.motion.ravenMotionFrameRate
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenMotion
import kotlin.math.abs
import kotlinx.coroutines.yield

@Composable
internal fun InlineSearchCollapsedRow(
    query: String,
    onExpandSearch: () -> Unit,
    searchButtonTestTag: String,
    searchButtonContainer: Boolean,
    leadingContent: @Composable RowScope.() -> Unit,
    trailingActions: @Composable RowScope.() -> Unit,
    effectiveExpanded: Boolean,
    expandProgress: Float,
    motionReduced: Boolean,
    layoutDirection: LayoutDirection,
) {
    val feedback = LocalRavenFeedback.current
    if (!effectiveExpanded || expandProgress < 0.99f) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    alpha = (1f - expandProgress * 2.2f).coerceIn(0f, 1f)
                    if (!motionReduced) {
                        val sign = if (layoutDirection == LayoutDirection.Rtl) 1f else -1f
                        translationX = sign * expandProgress * 12.dp.toPx()
                    }
                }
                .then(if (effectiveExpanded) Modifier.clearAndSetSemantics {} else Modifier),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            leadingContent()
            InlineSearchToggleButton(
                query = query,
                enabled = !effectiveExpanded,
                searchButtonContainer = searchButtonContainer,
                searchButtonTestTag = searchButtonTestTag,
                onClick = {
                    feedback.perform(RavenFeedbackEffect.TAP)
                    onExpandSearch()
                },
            )
            trailingActions()
        }
    }
}

@Composable
internal fun LibrarySearchRow(
    query: String,
    onQueryChange: (String) -> Unit,
    onExpandSearch: () -> Unit,
    placeholder: String,
    modifier: Modifier,
    searchButtonTestTag: String,
    searchButtonContainer: Boolean,
    leadingContent: @Composable RowScope.() -> Unit,
    trailingActions: @Composable RowScope.() -> Unit,
    state: LibrarySearchRowState,
    focus: LibrarySearchRowFocus,
) {
    val feedback = LocalRavenFeedback.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .ravenMotionFrameRate(active = state.isAnimating),
        contentAlignment = Alignment.Center,
    ) {
        InlineSearchCollapsedRow(
            query = query,
            onExpandSearch = onExpandSearch,
            searchButtonTestTag = searchButtonTestTag,
            searchButtonContainer = searchButtonContainer,
            leadingContent = leadingContent,
            trailingActions = trailingActions,
            effectiveExpanded = state.effectiveExpanded,
            expandProgress = state.expandProgress,
            motionReduced = state.motionReduced,
            layoutDirection = state.layoutDirection,
        )

        if (state.effectiveExpanded || state.expandProgress > 0.01f) {
            InlineSearchExpandedRow(
                query = query,
                onQueryChange = onQueryChange,
                placeholder = placeholder,
                effectiveExpanded = state.effectiveExpanded,
                expandProgress = { state.expandProgress },
                searchFocusRequester = focus.searchFocusRequester,
                onSearch = { focus.keyboardController?.hide() },
                onCollapse = focus.collapseSearch,
                onCancelClick = {
                    feedback.perform(RavenFeedbackEffect.TAP)
                    focus.collapseSearch()
                },
            )
        }
    }
}

/**
 * Compact single-line action/filter bar that embeds a right-anchored search icon button and
 * spring-expands in-place into [RavenSearchField] + 「取消」 when active (or while [query] is
 * non-empty). Used inside embedded 「鸦巢」 panes to reclaim vertical first-screen viewport while
 * preserving `raven_search_field` / `raven_search_clear`, auto-focus, BackHandler, Escape, and
 * [LocalMotionReduced] instant fallback.
 */
@Composable
internal fun LibraryExpandableInlineSearchRow(
    query: String,
    onQueryChange: (String) -> Unit,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    searchButtonTestTag: String = "inline_search_button",
    searchButtonContainer: Boolean = false,
    leadingContent: @Composable RowScope.() -> Unit,
    trailingActions: @Composable RowScope.() -> Unit = {},
) {
    val motionReduced = LocalMotionReduced.current
    val layoutDirection = LocalLayoutDirection.current
    val feedback = LocalRavenFeedback.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val searchFocusRequester = remember { FocusRequester() }
    val effectiveExpanded = expanded || query.isNotEmpty()
    var wasExpanded by remember { mutableStateOf(effectiveExpanded) }
    var userExpandTick by remember { mutableIntStateOf(0) }
    var lastHandledExpandTick by remember { mutableIntStateOf(0) }

    val targetProgress = if (effectiveExpanded) 1f else 0f
    val expandProgress by animateFloatAsState(
        targetValue = targetProgress,
        animationSpec = if (motionReduced) {
            snap()
        } else {
            RavenMotion.responsiveSpringSpec()
        },
        label = "libraryInlineExpandableSearchProgress",
    )
    val isAnimating = !motionReduced && abs(expandProgress - targetProgress) > 0.001f

    val collapseSearch = {
        focusManager.clearFocus()
        keyboardController?.hide()
        if (query.isNotEmpty()) {
            onQueryChange("")
        }
        onExpandedChange(false)
    }

    BackHandler(enabled = effectiveExpanded) {
        collapseSearch()
    }

    LaunchedEffect(effectiveExpanded, userExpandTick) {
        if (effectiveExpanded) {
            val explicitUserExpand = userExpandTick != lastHandledExpandTick
            val emptyExpandTransition = !wasExpanded && query.isEmpty()
            wasExpanded = true
            lastHandledExpandTick = userExpandTick
            if (explicitUserExpand || emptyExpandTransition) {
                yield()
                runCatching { searchFocusRequester.requestFocus() }
                keyboardController?.show()
            }
        } else if (wasExpanded) {
            wasExpanded = false
            focusManager.clearFocus()
            keyboardController?.hide()
        }
    }

    LibrarySearchRow(
        query = query, onQueryChange = onQueryChange, onExpandSearch = { userExpandTick += 1; onExpandedChange(true) },
        placeholder = placeholder, modifier = modifier, searchButtonTestTag = searchButtonTestTag,
        searchButtonContainer = searchButtonContainer, leadingContent = leadingContent, trailingActions = trailingActions,
        state = LibrarySearchRowState(effectiveExpanded = effectiveExpanded, expandProgress = expandProgress,
            motionReduced = motionReduced, layoutDirection = layoutDirection, isAnimating = isAnimating),
        focus = LibrarySearchRowFocus(searchFocusRequester = searchFocusRequester,
            keyboardController = keyboardController, collapseSearch = collapseSearch),
    )
}
