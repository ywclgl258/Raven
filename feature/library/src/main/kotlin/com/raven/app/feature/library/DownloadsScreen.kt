package com.raven.app.feature.library

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.component.ravenDismissImeOnScroll
import com.raven.app.core.designsystem.component.rememberRavenTopBarScrollFraction
import com.raven.app.core.model.SiteId
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

/**
 * Unified Downloads Center (`DownloadsScreen`) managing Video (Media3) & Gallery/Comic downloads.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DownloadsScreen(
    navigator: LibraryNavigator,
    modifier: Modifier = Modifier,
    siteId: SiteId? = null,
    embedded: Boolean = false,
    collectionLayout: LibraryCollectionLayout = defaultCollectionLayout(),
    viewModel: DownloadsViewModel = koinViewModel(
        key = "downloads_${siteId?.value.orEmpty()}",
        parameters = { parametersOf(DownloadsParams(siteId)) },
    ),
    onScrollFractionChange: ((Float) -> Unit)? = null,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val metadataEditor by viewModel.metadataEditor.collectAsStateWithLifecycle()
    DownloadsStorageRefreshEffect(viewModel)

    val controls = rememberDownloadScreenControls(collectionLayout)
    val actions = remember(viewModel, navigator) { downloadsScreenActions(viewModel, navigator) }
    val activeLayout = if (embedded) collectionLayout else controls.standaloneLayout
    val scroll = rememberDownloadsScrollHolders(
        embedded = embedded,
        activeLayout = activeLayout,
        effectiveSearchExpanded = controls.searchExpanded || uiState.searchQuery.isNotEmpty(),
        onScrollFractionChange = onScrollFractionChange,
    )
    BackHandler(enabled = uiState.selectionMode, onBack = viewModel::clearSelection)

    val scrollFractionProvider: () -> Float = remember(activeLayout, scroll.listScrollFractionState, scroll.gridScrollFractionState) {
        {
            if (activeLayout == LibraryCollectionLayout.WATERFALL) {
                scroll.gridScrollFractionState.value
            } else {
                scroll.listScrollFractionState.value
            }
        }
    }
    val topBarFrostedFractionProvider: () -> Float = remember(scroll.effectiveSearchExpanded, scrollFractionProvider) {
        { if (scroll.effectiveSearchExpanded) 1f else scrollFractionProvider() }
    }
    DownloadsContent(
        navigator, modifier.ravenDismissImeOnScroll(), embedded, actions, viewModel.actionFeedback, uiState, activeLayout,
        scrollState = DownloadsScrollState(
            listState = scroll.listState,
            gridState = scroll.gridState,
            contentTopPadding = scroll.contentTopPadding,
            effectiveSearchExpanded = scroll.effectiveSearchExpanded,
            scrollFractionProvider = scrollFractionProvider,
            topBarFrostedFractionProvider = topBarFrostedFractionProvider,
            topBarHeightPx = scroll.topBarHeightPx,
        ),
        controls = controls,
    )
    DownloadsOverlayHost(navigator, actions, uiState, controls, metadataEditor)
}

/** Reloads the free-space reading whenever the downloads screen returns to the foreground. */
@Composable
private fun DownloadsStorageRefreshEffect(viewModel: DownloadsViewModel) {
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) viewModel.refreshAvailableSpace()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
}

private data class DownloadsScrollHolders(
    val listState: LazyListState,
    val gridState: LazyStaggeredGridState,
    val contentTopPadding: Dp,
    val effectiveSearchExpanded: Boolean,
    val listScrollFractionState: State<Float>,
    val gridScrollFractionState: State<Float>,
    val topBarHeightPx: MutableIntState,
)

/**
 * Owns the list/grid scroll positions plus the derived top-bar padding and frosted fraction, so the
 * screen composable stays within the project's per-composable size budget.
 */
@Composable
private fun rememberDownloadsScrollHolders(
    embedded: Boolean,
    activeLayout: LibraryCollectionLayout,
    effectiveSearchExpanded: Boolean,
    onScrollFractionChange: ((Float) -> Unit)?,
): DownloadsScrollHolders {
    val listState = rememberLazyListState()
    val gridState = rememberLazyStaggeredGridState()
    val listScrollFractionState = rememberRavenTopBarScrollFraction(listState)
    val gridScrollFractionState = rememberRavenTopBarScrollFraction(gridState)
    val latestOnScrollFractionChange by rememberUpdatedState(onScrollFractionChange)
    val hasScrollCallback = onScrollFractionChange != null
    LaunchedEffect(embedded, activeLayout, listScrollFractionState, gridScrollFractionState, hasScrollCallback) {
        if (!embedded || !hasScrollCallback) return@LaunchedEffect
        snapshotFlow {
            if (activeLayout == LibraryCollectionLayout.WATERFALL) {
                gridScrollFractionState.value
            } else {
                listScrollFractionState.value
            }
        }.distinctUntilChanged().collect { latestOnScrollFractionChange?.invoke(it) }
    }
    LibraryReselectScrollEffect(listState, enabled = embedded && activeLayout == LibraryCollectionLayout.LIST)
    LibraryReselectScrollEffect(gridState, enabled = embedded && activeLayout == LibraryCollectionLayout.WATERFALL)

    val density = LocalDensity.current
    val topBarHeightPx = remember { mutableIntStateOf(0) }
    val fallbackTopPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 68.dp
    val contentTopPadding = when {
        embedded -> 4.dp
        topBarHeightPx.intValue > 0 -> with(density) { topBarHeightPx.intValue.toDp() } + 8.dp
        else -> fallbackTopPadding
    }
    return DownloadsScrollHolders(
        listState = listState,
        gridState = gridState,
        contentTopPadding = contentTopPadding,
        effectiveSearchExpanded = effectiveSearchExpanded,
        listScrollFractionState = listScrollFractionState,
        gridScrollFractionState = gridScrollFractionState,
        topBarHeightPx = topBarHeightPx,
    )
}

/** At most one overlay layer is composed so bottom sheets and dialogs can never stack. */
@Composable
private fun DownloadsOverlayHost(
    navigator: LibraryNavigator,
    actions: DownloadsScreenActions,
    uiState: DownloadsUiState,
    controls: DownloadsScreenControls,
    metadataEditor: DownloadMetadataEditorState?,
) {
    when (
        resolveDownloadsOverlayLayer(
            showOrganization = controls.hasOrganizationSheet,
            showItemMenu = controls.activeMenuTarget != null,
            showMetadata = metadataEditor != null,
            showBatch = controls.hasBatchDialog,
            showItemDialogs = controls.hasItemDialog || uiState.integrityState != null,
            showClean = controls.showCleanCompletedConfirm,
        )
    ) {
        DownloadsOverlayLayer.ORGANIZATION -> DownloadOrganizationSheets(actions, uiState, controls)
        DownloadsOverlayLayer.ITEM_MENU -> DownloadMenuSheet(navigator, actions, uiState, controls)
        DownloadsOverlayLayer.METADATA -> metadataEditor?.let { state ->
            DownloadMetadataEditorSheet(state, actions.tools.saveMetadata, actions.tools.dismissMetadataEditor)
        }
        DownloadsOverlayLayer.BATCH -> DownloadBatchDialogs(actions, uiState, controls)
        DownloadsOverlayLayer.ITEM_DIALOGS -> DownloadItemDialogs(actions, uiState, controls)
        DownloadsOverlayLayer.CLEAN -> DownloadCleanDialog(actions, uiState, controls)
        null -> Unit
    }
}
