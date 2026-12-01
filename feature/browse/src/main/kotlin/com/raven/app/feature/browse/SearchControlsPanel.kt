package com.raven.app.feature.browse

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenSearchField
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.model.SiteDescriptor

@Composable
internal fun ColumnScope.SearchCollapsibleControls(
    queryActions: SearchQueryActions,
    sites: SearchSiteActions,
    saved: SavedSearchActions,
    uiState: SearchUiState,
    overlays: SearchOverlays,
    activeSite: SiteDescriptor?,
    isCustomSort: Boolean,
    hasDateFilter: Boolean,
    dateChipLabel: String,
    controlsVisible: MutableState<Boolean>,
    headerEnter: EnterTransition,
    headerExit: ExitTransition,
) {
    val colors = LocalRavenColors.current
    AnimatedVisibility(
        visible = controlsVisible.value,
        enter = headerEnter,
        exit = headerExit,
        modifier = Modifier.testTag("search_collapsible_controls"),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Unified RavenSearchField + Advanced Filter & Save actions
            SearchQueryField(queryActions, uiState, overlays, activeSite, controlsVisible)

            SearchSavedNotice(saved, uiState)

            // Live TagDictionary suggestions bar
            SearchTagSuggestions(queryActions, uiState, controlsVisible)

            // Mode-specific controls row (Sort + Date Range + Scope / Cross-Site sources)
            SearchModeFilters(
                queryActions, sites, uiState, overlays, activeSite, isCustomSort, hasDateFilter,
                dateChipLabel, controlsVisible,
            )

            HorizontalDivider(
                modifier = Modifier.padding(top = 4.dp),
                thickness = 0.5.dp,
                color = colors.hairline,
            )
        }
    }
}

@Composable
internal fun searchHeaderTransitions(
    motionReduced: Boolean,
): Pair<EnterTransition, ExitTransition> {
    val headerEnter = if (motionReduced) {
        EnterTransition.None
    } else {
        expandVertically(
            animationSpec = tween(
                durationMillis = RavenMotion.TAB_TRANSITION_DURATION_MS,
                easing = RavenMotion.HarmonyDecelerationEasing,
            ),
        ) + fadeIn(
            animationSpec = tween(
                durationMillis = RavenMotion.CHIP_TRANSITION_DURATION_MS,
                easing = RavenMotion.HarmonyDecelerationEasing,
            ),
        )
    }
    val headerExit = if (motionReduced) {
        ExitTransition.None
    } else {
        shrinkVertically(
            animationSpec = tween(
                durationMillis = RavenMotion.CHIP_TRANSITION_DURATION_MS,
                easing = RavenMotion.HarmonyDecelerationEasing,
            ),
        ) + fadeOut(
            animationSpec = tween(
                durationMillis = RavenMotion.CHIP_TRANSITION_DURATION_MS - 30,
                easing = RavenMotion.HarmonyDecelerationEasing,
            ),
        )
    }
    return headerEnter to headerExit
}

@Composable
internal fun rememberSearchScrollConnection(
    hasActiveResults: Boolean,
    controlsVisible: MutableState<Boolean>,
): NestedScrollConnection {
    val currentHasResults by rememberUpdatedState(hasActiveResults)
    val autoHideScrollConnection = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (!currentHasResults) return Offset.Zero
                if (source != NestedScrollSource.UserInput) return Offset.Zero
                if (available.y < 0f && controlsVisible.value) {
                    controlsVisible.value = false
                }
                return Offset.Zero
            }
        }
    }
    return autoHideScrollConnection
}

@Composable
internal fun ResetSearchScrollOnStageChange(
    uiState: SearchUiState,
    controlsVisible: MutableState<Boolean>,
    resultsAtTop: MutableState<Boolean>,
) {
    LaunchedEffect(
        uiState.mode,
        uiState.hasSearchedSingleSite,
        uiState.hasSearchedCrossSite,
        uiState.submittedQuery,
    ) {
        controlsVisible.value = true
        resultsAtTop.value = true
    }
}

@Composable
internal fun SearchControlsAtListTop(
    controlsVisible: MutableState<Boolean>,
    resultsAtTop: MutableState<Boolean>,
) {
    LaunchedEffect(resultsAtTop.value) {
        val atTop = resultsAtTop.value
        if (SearchControlsVisibility.shouldShow(forcedVisible = false, atAbsoluteTop = atTop)) {
            controlsVisible.value = true
        } else if (controlsVisible.value) {
            controlsVisible.value = false
        }
    }
}
