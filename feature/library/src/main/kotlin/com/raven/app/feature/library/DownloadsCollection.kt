package com.raven.app.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import com.raven.app.core.designsystem.component.RavenDownloadListSkeleton
import com.raven.app.core.designsystem.theme.LocalRavenColors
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
    val colors = LocalRavenColors.current
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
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
            scrollFraction = scrollState.scrollFraction,
            topBarFrostedFraction = scrollState.topBarFrostedFraction,
            topBarHeightPx = scrollState.topBarHeightPx,
            controls = controls,
        )

        DownloadsSelectionToolbar(actions, uiState, controls)
        LibraryActionFeedbackHost(actionFeedback, uiState.selectionMode, scrollState.scrollFraction > 0f)
    }
}
