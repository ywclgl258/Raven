package com.raven.app.core.designsystem.component

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.RavenLayout
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.rememberRavenInterpolatedTextStyle
import com.raven.app.core.designsystem.theme.rememberRavenWindowSize
import com.raven.app.core.designsystem.theme.resolveRavenHeightClass
import kotlinx.coroutines.yield
import kotlin.math.abs

internal data class ExpandableSearchUiState(
    val readExpandProgress: () -> Float,
    val isAnimating: Boolean,
    val showRestingRow: Boolean,
    val showActiveRow: Boolean,
    val searchFocusRequester: FocusRequester,
    val collapseSearch: () -> Unit,
    val clampedTitleAlpha: Float,
    val barMinHeight: androidx.compose.ui.unit.Dp,
    val resolvedTitleStyle: TextStyle,
)

@Composable
private fun rememberExpandableSearchState(
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    searchExpanded: Boolean,
    onSearchExpandedChange: (Boolean) -> Unit,
    collapseFraction: Float,
    titleAlpha: Float,
): ExpandableSearchUiState {
    val motionReduced = LocalMotionReduced.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val searchFocusRequester = remember { FocusRequester() }
    var wasExpanded by remember { mutableStateOf(searchExpanded) }

    val targetProgress = if (searchExpanded) 1f else 0f
    val expandProgressState = animateFloatAsState(
        targetValue = targetProgress,
        animationSpec = if (motionReduced) snap() else RavenMotion.responsiveSpringSpec(),
        label = "ravenExpandableSearchProgress",
    )
    val isAnimating by remember(motionReduced, targetProgress) {
        derivedStateOf { !motionReduced && abs(expandProgressState.value - targetProgress) > 0.001f }
    }
    val showRestingRow by remember(searchExpanded) {
        derivedStateOf { !searchExpanded || expandProgressState.value < 0.99f }
    }
    val showActiveRow by remember(searchExpanded) {
        derivedStateOf { searchExpanded || expandProgressState.value > 0.01f }
    }
    val readExpandProgress: () -> Float = { expandProgressState.value }

    val collapseSearch = {
        focusManager.clearFocus()
        keyboardController?.hide()
        if (searchQuery.isNotEmpty()) {
            onSearchQueryChange("")
        }
        onSearchExpandedChange(false)
    }

    BackHandler(enabled = searchExpanded) {
        collapseSearch()
    }

    LaunchedEffect(searchExpanded) {
        if (searchExpanded) {
            wasExpanded = true
            yield()
            runCatching { searchFocusRequester.requestFocus() }
            keyboardController?.show()
        } else if (wasExpanded) {
            wasExpanded = false
            focusManager.clearFocus()
            keyboardController?.hide()
        }
    }

    val metrics = rememberExpandableSearchBarMetrics(collapseFraction, titleAlpha)
    return ExpandableSearchUiState(
        readExpandProgress = readExpandProgress,
        isAnimating = isAnimating,
        showRestingRow = showRestingRow,
        showActiveRow = showActiveRow,
        searchFocusRequester = searchFocusRequester,
        collapseSearch = collapseSearch,
        clampedTitleAlpha = metrics.clampedTitleAlpha,
        barMinHeight = metrics.barMinHeight,
        resolvedTitleStyle = metrics.resolvedTitleStyle,
    )
}

private data class ExpandableSearchBarMetrics(
    val clampedTitleAlpha: Float,
    val barMinHeight: androidx.compose.ui.unit.Dp,
    val resolvedTitleStyle: TextStyle,
)

@Composable
private fun rememberExpandableSearchBarMetrics(
    collapseFraction: Float,
    titleAlpha: Float,
): ExpandableSearchBarMetrics {
    val clampedCollapse = if (collapseFraction.isFinite()) collapseFraction.coerceIn(0f, 1f) else 0f
    val clampedTitleAlpha = if (titleAlpha.isFinite()) titleAlpha.coerceIn(0f, 1f) else 1f
    val windowSize = rememberRavenWindowSize()
    val barMinHeight = resolveTopBarMinHeight(
        resolveRavenHeightClass(windowSize.heightDp),
        expanded = clampedCollapse < 0.5f && windowSize.widthDp >= RavenLayout.BREAKPOINT_LG_DP,
    )
    val resolvedTitleStyle = rememberRavenInterpolatedTextStyle(
        restStyle = MaterialTheme.typography.titleLarge,
        emphasizedStyle = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
        fraction = clampedCollapse,
        restWidth = 100f,
        emphasizedWidth = 98f,
    )
    return ExpandableSearchBarMetrics(
        clampedTitleAlpha = clampedTitleAlpha,
        barMinHeight = barMinHeight,
        resolvedTitleStyle = resolvedTitleStyle,
    )
}

/**
 * Top app bar with right-anchored, spring-expanding inline search built on [RavenTopBar] chrome
 * and [RavenSearchField] tokens.
 *
 * - At rest (`searchExpanded == false`), displays a restrained `>= 48dp` search icon button at the
 *   trailing edge (tagged with [searchButtonTestTag]).
 * - When `searchExpanded == true`, anchors the pill's trailing edge and expands its leading edge
 *   with [RavenMotion.responsiveSpringSpec] (`snap()` under [LocalMotionReduced]), fades out the
 *   resting chrome, reveals a `>= 48dp` 「取消」 action, requests focus automatically, and supports
 *   system back ([BackHandler]) and Escape key dismissal.
 * - Preserves `testTag("raven_search_field")` and `testTag("raven_search_clear")` via
 *   [RavenSearchField] and votes LTPO high refresh rate strictly during the expand/collapse spring.
 */
@Composable
fun RavenExpandableSearchTopBar(
    title: String?,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    searchExpanded: Boolean,
    onSearchExpandedChange: (Boolean) -> Unit,
    searchPlaceholder: String = "搜索...",
    frosted: Boolean = false,
    frostedFraction: Float? = null,
    showBottomHairline: Boolean = true,
    applyStatusBarsPadding: Boolean = true,
    collapseFraction: Float = 0f,
    ambientTint: Color? = null,
    navigationIcon: (@Composable () -> Unit)? = null,
    titleContent: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    searchButtonTestTag: String = "topbar_search_button",
    onSearch: ((String) -> Unit)? = null,
    titleAlpha: Float = 1f,
    ambientGlowAlpha: Float = 0.12f,
) {
    val ui = rememberExpandableSearchState(
        searchQuery = searchQuery,
        onSearchQueryChange = onSearchQueryChange,
        searchExpanded = searchExpanded,
        onSearchExpandedChange = onSearchExpandedChange,
        collapseFraction = collapseFraction,
        titleAlpha = titleAlpha,
    )
    RavenTopBarContainer(
        modifier = modifier, frosted = frosted, frostedFraction = frostedFraction,
        showBottomHairline = showBottomHairline, applyStatusBarsPadding = applyStatusBarsPadding,
        ambientTint = ambientTint, ambientGlowAlpha = ambientGlowAlpha,
    ) {
        ExpandableSearchContent(
            ui = ui,
            title = title,
            subtitle = subtitle,
            titleContent = titleContent,
            navigationIcon = navigationIcon,
            actions = actions,
            searchQuery = searchQuery,
            onSearchQueryChange = onSearchQueryChange,
            searchExpanded = searchExpanded,
            applyStatusBarsPadding = applyStatusBarsPadding,
            searchPlaceholder = searchPlaceholder,
            onSearch = onSearch,
            onSearchExpandedChange = onSearchExpandedChange,
            searchButtonTestTag = searchButtonTestTag,
        )
    }
}

