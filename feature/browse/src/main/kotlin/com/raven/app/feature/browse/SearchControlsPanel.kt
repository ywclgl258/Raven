package com.raven.app.feature.browse

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFilterChipRow
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.model.MediaKind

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
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    var wasVisible by remember { mutableStateOf(controlsVisible.value) }
    LaunchedEffect(controlsVisible.value) {
        if (!controlsVisible.value && wasVisible) {
            focusManager.clearFocus()
            keyboardController?.hide()
        }
        wasVisible = controlsVisible.value
    }
    AnimatedVisibility(
        visible = controlsVisible.value,
        enter = headerEnter,
        exit = headerExit,
        modifier = Modifier.testTag("search_collapsible_controls"),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            SearchQueryField(queryActions, uiState)
            SearchScopeControls(uiState, overlays::open)
            SearchActiveFilterSummary(uiState, queryActions)
            if (uiState.mode == SearchMode.SINGLE_SITE) {
                BrowseMediaKindSelector(uiState.mediaKinds, uiState.effectiveMediaKind, queryActions.onSelectMediaKind)
            }
            SearchTagSuggestions(queryActions, uiState, controlsVisible)
            SearchSavedNotice(saved, uiState)
            HorizontalDivider(
                thickness = 0.5.dp,
                color = colors.hairline,
            )
        }
    }
}

@Composable
internal fun BrowseMediaKindSelector(kinds: List<MediaKind>, selected: MediaKind?, onSelect: (MediaKind) -> Unit) {
    if (kinds.size < 2) return
    RavenFilterChipRow(
        items = kinds,
        selectedItem = selected,
        labelProvider = { if (it == MediaKind.PHOTO) "图库" else it.displayLabel() },
        onItemSelected = onSelect,
        keyProvider = { it.name },
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
    )
}

internal fun browseSectionTransitions(motionReduced: Boolean): Pair<EnterTransition, ExitTransition> =
    RavenMotion.sectionExpandEnter(motionReduced) to RavenMotion.sectionExpandExit(motionReduced)

@Composable
internal fun rememberSearchScrollConnection(
    hasActiveResults: Boolean,
    controlsVisible: MutableState<Boolean>,
): NestedScrollConnection {
    val currentHasResults by rememberUpdatedState(hasActiveResults)
    val thresholdPx = with(LocalDensity.current) { 24.dp.toPx() }
    val autoHideScrollConnection = remember(controlsVisible, thresholdPx) {
        var accumulatedUpwardPx = 0f
        object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (!currentHasResults || source != NestedScrollSource.UserInput) return Offset.Zero
                when {
                    consumed.y < 0f -> {
                        accumulatedUpwardPx = 0f
                        if (controlsVisible.value) controlsVisible.value = false
                    }
                    consumed.y > 0f && !controlsVisible.value -> {
                        accumulatedUpwardPx += consumed.y
                        if (SearchControlsVisibility.shouldRevealOnUpwardScroll(accumulatedUpwardPx, thresholdPx)) {
                            controlsVisible.value = true
                            accumulatedUpwardPx = 0f
                        }
                    }
                }
                return Offset.Zero
            }
        }
    }
    return autoHideScrollConnection
}
