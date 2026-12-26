package com.raven.app.feature.library

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import com.raven.app.core.designsystem.component.RavenDownloadListSkeleton
import com.raven.app.core.designsystem.theme.ravenSilkAmbientCanvas
import kotlinx.coroutines.flow.Flow
import java.io.Serializable

internal data class DownloadCardKey(val sectionKey: String, val itemId: String) : Serializable

internal fun downloadIdForCardKey(key: Any): String? = (key as? DownloadCardKey)?.itemId

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DownloadsCollection(
    navigator: LibraryNavigator,
    embedded: Boolean,
    actions: DownloadsScreenActions,
    uiState: DownloadsUiState,
    activeLayout: LibraryCollectionLayout,
    listState: LazyListState,
    gridState: LazyStaggeredGridState,
    contentTopPadding: Dp,
    effectiveSearchExpanded: Boolean,
    controls: DownloadsScreenControls,
) {
    if (uiState.isLoading) {
        // v4.0: skeleton stays invisible for the first 200ms so <300ms loads never flash.
        RavenDownloadListSkeleton(modifier = Modifier.fillMaxSize().padding(top = contentTopPadding))
        return
    }
    if (activeLayout == LibraryCollectionLayout.WATERFALL) {
        DownloadsWaterfallContent(
            uiState = uiState,
            actions = actions,
            navigator = navigator,
            gridState = gridState,
            contentTopPadding = contentTopPadding,
            showInlineSearch = embedded,
            searchExpanded = effectiveSearchExpanded,
            onSearchExpandedChange = { controls.searchExpanded = it },
            onMenuTarget = { controls.activeMenuTarget = it },
            onOpenLayoutSheet = { controls.showLayoutSheet = true },
            onOpenGroupManager = { controls.showGroupManager = true },
            onCleanCompleted = {
                controls.includePinnedInClean = false
                controls.showCleanCompletedConfirm = true
            },
        )
    } else {
        DownloadsListContent(
            uiState = uiState,
            actions = actions,
            navigator = navigator,
            listState = listState,
            contentTopPadding = contentTopPadding,
            showInlineSearch = embedded,
            searchExpanded = effectiveSearchExpanded,
            onSearchExpandedChange = { controls.searchExpanded = it },
            onMenuTarget = { controls.activeMenuTarget = it },
            onOpenLayoutSheet = { controls.showLayoutSheet = true },
            onOpenGroupManager = { controls.showGroupManager = true },
            onCleanCompleted = {
                controls.includePinnedInClean = false
                controls.showCleanCompletedConfirm = true
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DownloadsContent(
    navigator: LibraryNavigator,
    modifier: Modifier,
    embedded: Boolean,
    actions: DownloadsScreenActions,
    actionFeedback: Flow<String>,
    uiState: DownloadsUiState,
    activeLayout: LibraryCollectionLayout,
    scrollState: DownloadsScrollState,
    controls: DownloadsScreenControls,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .then(if (embedded) Modifier else Modifier.ravenSilkAmbientCanvas())
            .testTag("downloads_screen"),
    ) {
        DownloadsCollection(
            navigator = navigator,
            embedded = embedded,
            actions = actions,
            uiState = uiState,
            activeLayout = activeLayout,
            listState = scrollState.listState,
            gridState = scrollState.gridState,
            contentTopPadding = scrollState.contentTopPadding,
            effectiveSearchExpanded = scrollState.effectiveSearchExpanded,
            controls = controls,
        )

        DownloadsTopBar(
            navigator = navigator,
            embedded = embedded,
            actions = actions,
            uiState = uiState,
            activeLayout = activeLayout,
            effectiveSearchExpanded = scrollState.effectiveSearchExpanded,
            scrollFractionProvider = scrollState.scrollFractionProvider,
            topBarFrostedFractionProvider = scrollState.topBarFrostedFractionProvider,
            topBarHeightPx = scrollState.topBarHeightPx,
            controls = controls,
        )

        DownloadsSelectionToolbar(actions, uiState, controls)
        val isScrolled by remember(scrollState.scrollFractionProvider) {
            derivedStateOf { scrollState.scrollFractionProvider() > 0f }
        }
        LibraryActionFeedbackHost(actionFeedback, uiState.selectionMode, isScrolled)
    }
}
