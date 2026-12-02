package com.raven.app.feature.library

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.component.RavenCircularProgress
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.SiteId

@Composable
internal fun LibraryHubTopBar(
    selectedTab: LibraryHubTab,
    favoritesSelected: Boolean,
    topBarSearchAction: (@Composable () -> Unit)?,
    downloadsViewModel: DownloadsViewModel?,
    favoritesViewModel: FavoritesViewModel?,
    activeScrollFraction: Float,
    collectionLayout: MutableState<LibraryCollectionLayout>,
) {
    val colors = LocalRavenColors.current
    RavenTopBar(
        title = "鸦巢",
        frostedFraction = activeScrollFraction,
        collapseFraction = activeScrollFraction,
        showBottomHairline = activeScrollFraction > 0.05f,
        ambientTint = colors.crimson,
        ambientGlowAlpha = 0.08f,
        actions = {
            topBarSearchAction?.invoke()
            if ((selectedTab == LibraryHubTab.SHELVES && favoritesSelected) || selectedTab == LibraryHubTab.DOWNLOADS) {
                LibraryCollectionLayoutButton(
                    layout = collectionLayout.value,
                    onToggle = { collectionLayout.value = collectionLayout.value.toggled() },
                )
            }
            if ((selectedTab == LibraryHubTab.SHELVES && favoritesSelected) && favoritesViewModel != null) {
                val favoritesState by favoritesViewModel.uiState.collectAsStateWithLifecycle()
                RavenIconButton(
                    onClick = { favoritesViewModel.toggleSelectionMode() },
                    modifier = Modifier.testTag("favorites_multiselect_button"),
                    contentDescription = "批量管理",
                ) {
                    Icon(
                        imageVector = if (favoritesState.selectionMode) RavenIcons.Filled.CheckBox else RavenIcons.Outlined.CheckBox,
                        contentDescription = null,
                        tint = if (favoritesState.selectionMode) colors.crimson else colors.inkPrimary,
                    )
                }
            }
            if (selectedTab == LibraryHubTab.DOWNLOADS) {
                downloadsViewModel?.let { DownloadsSyncButton(viewModel = it) }
            }
        },
    )
}

@Composable
internal fun ColumnScope.ShelfHubTabContent(
    selectedTab: LibraryHubTab,
    favoritesSelected: Boolean,
    navigator: LibraryNavigator,
    siteId: SiteId?,
    localLibrary: @Composable () -> Unit,
    downloadsViewModel: DownloadsViewModel?,
    favoritesViewModel: FavoritesViewModel?,
    shelvesContent: @Composable () -> Unit,
    scrollSink: (Float) -> Unit,
    collectionLayout: MutableState<LibraryCollectionLayout>,
) {
    CompositionLocalProvider(LocalLibraryHubScrollSink provides scrollSink) {
        Box(Modifier.weight(1f)) {
            when (selectedTab) {
                LibraryHubTab.SHELVES -> if (favoritesSelected) {
                    favoritesViewModel?.let {
                        FavoritesScreen(
                            navigator = navigator,
                            siteId = siteId,
                            embedded = true,
                            collectionLayout = collectionLayout.value,
                            viewModel = it,
                            onScrollFractionChange = scrollSink,
                        )
                    }
                } else shelvesContent()
                LibraryHubTab.DOWNLOADS -> downloadsViewModel?.let {
                    DownloadsScreen(
                        navigator = navigator,
                        siteId = siteId,
                        embedded = true,
                        collectionLayout = collectionLayout.value,
                        viewModel = it,
                        onScrollFractionChange = scrollSink,
                    )
                }
                LibraryHubTab.LOCAL -> localLibrary()
                LibraryHubTab.IMAGE_FAVORITES -> ImageFavoritesScreen(
                    navigator = navigator,
                    embedded = true,
                    onScrollFractionChange = scrollSink,
                )
            }
        }
    }
}

/** 离线下载分栏顶栏的「同步磁盘」按钮；状态收集独立成子组合，避免无 VM 场景提前求值。 */
@Composable
internal fun DownloadsSyncButton(viewModel: DownloadsViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    DownloadsSyncButton(state.isSyncingDisk, viewModel::syncFromDisk)
}

@Composable
internal fun DownloadsSyncButton(syncing: Boolean, onSync: () -> Unit) {
    val colors = LocalRavenColors.current
    RavenIconButton(
        onClick = onSync,
        enabled = !syncing,
        modifier = Modifier.testTag("downloads_sync_disk_button"),
        contentDescription = if (syncing) null else "同步磁盘离线记录",
    ) {
        if (syncing) {
            RavenCircularProgress(
                modifier = Modifier.size(18.dp),
                strokeWidth = 2.dp,
                color = colors.crimson,
            )
        } else {
            Icon(
                imageVector = RavenIcons.Outlined.Sync,
                contentDescription = null,
                tint = colors.inkPrimary,
            )
        }
    }
}
