package com.raven.app.feature.browse

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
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
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenMotion

@Composable
internal fun ColumnScope.SearchCollapsibleControls(
    queryActions: SearchQueryActions,
    saved: SavedSearchActions,
    uiState: SearchUiState,
    overlays: SearchOverlays,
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
            SearchQueryField(queryActions, uiState)
            SearchScopeControls(uiState, overlays::open)
            SearchTagSuggestions(queryActions, uiState, controlsVisible)
            SearchSavedNotice(saved, uiState)
            HorizontalDivider(
                thickness = 0.5.dp,
                color = colors.hairline,
            )
        }
    }
}

internal fun browseSectionTransitions(motionReduced: Boolean): Pair<EnterTransition, ExitTransition> =
    RavenMotion.sectionExpandEnter(motionReduced) to RavenMotion.sectionExpandExit(motionReduced)

@Composable
internal fun rememberSearchScrollConnection(
    hasActiveResults: Boolean,
    controlsVisible: MutableState<Boolean>,
): NestedScrollConnection {
    val currentHasResults by rememberUpdatedState(hasActiveResults)
    val autoHideScrollConnection = remember(controlsVisible) {
        object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (!currentHasResults) return Offset.Zero
                if (source != NestedScrollSource.UserInput) return Offset.Zero
                if (consumed.y < 0f && controlsVisible.value) {
                    controlsVisible.value = false
                }
                return Offset.Zero
            }
        }
    }
    return autoHideScrollConnection
}
