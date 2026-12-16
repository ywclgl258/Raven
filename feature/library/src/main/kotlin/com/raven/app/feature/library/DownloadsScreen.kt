package com.raven.app.feature.library

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) viewModel.refreshAvailableSpace()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val controls = rememberDownloadScreenControls(collectionLayout)
    val actions = remember(viewModel, navigator) { downloadsScreenActions(viewModel, navigator) }
    val effectiveSearchExpanded = controls.searchExpanded || uiState.searchQuery.isNotEmpty()
    val activeLayout = if (embedded) collectionLayout else controls.standaloneLayout

    val listState = rememberLazyListState()
    val gridState = rememberLazyStaggeredGridState()
    val listScrollFraction by rememberRavenTopBarScrollFraction(listState)
    val gridScrollFraction by rememberRavenTopBarScrollFraction(gridState)
    val scrollFraction = if (activeLayout == LibraryCollectionLayout.WATERFALL) {
        gridScrollFraction
    } else {
        listScrollFraction
    }
    LaunchedEffect(embedded, scrollFraction, onScrollFractionChange) {
        if (embedded) {
            onScrollFractionChange?.invoke(scrollFraction)
        }
    }
    LibraryReselectScrollEffect(listState, enabled = embedded && activeLayout == LibraryCollectionLayout.LIST)
    LibraryReselectScrollEffect(gridState, enabled = embedded && activeLayout == LibraryCollectionLayout.WATERFALL)
    BackHandler(enabled = uiState.selectionMode, onBack = viewModel::clearSelection)

    val density = LocalDensity.current
    val topBarHeightPx = remember { mutableIntStateOf(0) }
    val fallbackTopPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 68.dp
    val contentTopPadding = if (embedded) {
        4.dp
    } else if (topBarHeightPx.intValue > 0) {
        with(density) { topBarHeightPx.intValue.toDp() } + 8.dp
    } else {
        fallbackTopPadding
    }
    val topBarFrostedFraction = if (effectiveSearchExpanded) maxOf(scrollFraction, 1f) else scrollFraction

    DownloadsContent(
        navigator, modifier, embedded, actions, viewModel.actionFeedback, uiState, activeLayout,
        scrollState = DownloadsScrollState(listState = listState, gridState = gridState, contentTopPadding = contentTopPadding,
            effectiveSearchExpanded = effectiveSearchExpanded, scrollFraction = scrollFraction, topBarFrostedFraction = topBarFrostedFraction, topBarHeightPx = topBarHeightPx),
        controls = controls,
    )

    // At most one overlay layer is composed so bottom sheets and dialogs can never stack.
    val overlayLayer = resolveDownloadsOverlayLayer(
        showOrganization = controls.hasOrganizationSheet,
        showItemMenu = controls.activeMenuTarget != null,
        showMetadata = metadataEditor != null,
        showBatch = controls.hasBatchDialog,
        showItemDialogs = controls.hasItemDialog || uiState.integrityState != null,
        showClean = controls.showCleanCompletedConfirm,
    )
    when (overlayLayer) {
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
