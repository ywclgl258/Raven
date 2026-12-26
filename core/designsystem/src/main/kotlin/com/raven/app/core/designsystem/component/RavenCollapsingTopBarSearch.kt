package com.raven.app.core.designsystem.component

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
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
    val expandSearchFromUser: () -> Unit,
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
    var userExpandTick by remember { mutableIntStateOf(0) }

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

    val expandSearchFromUser: () -> Unit = {
        userExpandTick += 1
        onSearchExpandedChange(true)
    }

    BackHandler(enabled = searchExpanded) {
        collapseSearch()
    }

    ExpandableSearchFocusEffect(
        searchExpanded = searchExpanded,
        searchQuery = searchQuery,
        userExpandTick = userExpandTick,
        searchFocusRequester = searchFocusRequester,
    )

    val metrics = rememberExpandableSearchBarMetrics(collapseFraction, titleAlpha)
    return ExpandableSearchUiState(
        readExpandProgress = readExpandProgress,
        isAnimating = isAnimating,
        showRestingRow = showRestingRow,
        showActiveRow = showActiveRow,
        searchFocusRequester = searchFocusRequester,
        expandSearchFromUser = expandSearchFromUser,
        collapseSearch = collapseSearch,
        clampedTitleAlpha = metrics.clampedTitleAlpha,
        barMinHeight = metrics.barMinHeight,
        resolvedTitleStyle = metrics.resolvedTitleStyle,
    )
}

@Composable
private fun ExpandableSearchFocusEffect(
    searchExpanded: Boolean,
    searchQuery: String,
    userExpandTick: Int,
    searchFocusRequester: FocusRequester,
) {
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    var wasExpanded by remember { mutableStateOf(searchExpanded) }
    var lastHandledExpandTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(searchExpanded, userExpandTick) {
        if (searchExpanded) {
            val explicitUserExpand = userExpandTick != lastHandledExpandTick
            val emptyExpandTransition = !wasExpanded && searchQuery.isEmpty()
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
 * - At rest (`state.searchExpanded == false`), displays a restrained `>= 48dp` search icon button at the
 *   trailing edge (tagged with [RavenSearchTopBarState.searchButtonTestTag]).
 * - When `state.searchExpanded == true`, anchors the pill's trailing edge and expands its leading edge
 *   with [RavenMotion.responsiveSpringSpec] (`snap()` under [LocalMotionReduced]), fades out the
 *   resting chrome, reveals a `>= 48dp` 「取消」 action, requests focus automatically, and supports
 *   system back ([BackHandler]) and Escape key dismissal.
 * - Preserves `testTag("raven_search_field")` and `testTag("raven_search_clear")` via
 *   [RavenSearchField] and votes LTPO high refresh rate strictly during the expand/collapse spring.
 */
@Composable
fun RavenExpandableSearchTopBar(
    modifier: Modifier = Modifier,
    state: RavenSearchTopBarState,
    style: RavenSearchTopBarStyle = RavenSearchTopBarStyle(),
) {
    val ui = rememberExpandableSearchState(
        searchQuery = state.searchQuery,
        onSearchQueryChange = state.onSearchQueryChange,
        searchExpanded = state.searchExpanded,
        onSearchExpandedChange = state.onSearchExpandedChange,
        collapseFraction = style.collapseFraction,
        titleAlpha = style.titleAlpha,
    )
    RavenTopBarContainer(
        modifier = modifier,
        frosted = style.frosted,
        frostedFraction = style.frostedFraction,
        frostedFractionProvider = style.frostedFractionProvider,
        showBottomHairline = style.showBottomHairline,
        applyStatusBarsPadding = style.applyStatusBarsPadding,
        ambientTint = style.ambientTint,
        ambientGlowAlpha = style.ambientGlowAlpha,
    ) {
        ExpandableSearchContent(
            ui = ui,
            title = state.title,
            subtitle = state.subtitle,
            titleContent = style.titleContent,
            navigationIcon = style.navigationIcon,
            actions = style.actions,
            searchQuery = state.searchQuery,
            onSearchQueryChange = state.onSearchQueryChange,
            searchExpanded = state.searchExpanded,
            applyStatusBarsPadding = style.applyStatusBarsPadding,
            searchPlaceholder = state.searchPlaceholder,
            onSearch = state.onSearch,
            onSearchExpandedChange = state.onSearchExpandedChange,
            searchButtonTestTag = state.searchButtonTestTag,
        )
    }
}

