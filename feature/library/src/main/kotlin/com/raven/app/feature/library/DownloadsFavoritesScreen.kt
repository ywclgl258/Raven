package com.raven.app.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.state.enumStateSaver
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.SiteId
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

/**
 * 「下载与收藏」：把下载中心与收藏整合为一个一级入口。
 *
 * 顶部为双分栏大按钮（下载 / 收藏），下方按分栏复用 [DownloadsScreen] 与 [FavoritesScreen] 的内容，
 * 两者共享各自的 ViewModel，所以计数与操作状态保持一致。
 */
@Composable
fun DownloadsFavoritesScreen(
    navigator: LibraryNavigator,
    modifier: Modifier = Modifier,
    siteId: SiteId? = null,
    initialTab: String = "downloads",
    downloadsViewModel: DownloadsViewModel = koinViewModel(
        key = "downloads_${siteId?.value.orEmpty()}",
        parameters = { parametersOf(DownloadsParams(siteId)) },
    ),
    favoritesViewModel: FavoritesViewModel = koinViewModel(
        key = "favorites_${siteId?.value.orEmpty()}",
        parameters = { parametersOf(FavoritesParams(siteId)) },
    ),
) {
    val colors = LocalRavenColors.current
    val downloadsState by downloadsViewModel.uiState.collectAsStateWithLifecycle()
    val favoritesVisibility by favoritesViewModel.visibility.collectAsStateWithLifecycle(
        initialValue = favoritesViewModel.currentVisibility(),
    )
    val favoritesCurrentVisibility = favoritesViewModel.currentVisibility()
    val favoritesCached by favoritesViewModel.uiState.collectAsStateWithLifecycle()
    val favoritesState = resolveVisibleFavoritesState(favoritesCached, favoritesVisibility, favoritesCurrentVisibility)
    val selectedTabState = rememberSaveable(
        siteId?.value, initialTab,
        saver = enumStateSaver(CollectionTab.entries, CollectionTab::tabKey),
    ) {
        mutableStateOf(CollectionTab.fromKey(initialTab))
    }
    val collectionLayoutState = rememberSaveable(saver = LibraryCollectionLayoutSaver) {
        mutableStateOf(defaultCollectionLayout())
    }
    val showClearSiteConfirmState = rememberSaveable { mutableStateOf(false) }
    val controls = CollectionControls(selectedTabState, collectionLayoutState, showClearSiteConfirmState)
    val tabStateHolder = rememberSaveableStateHolder()
    val selectedTab = controls.selectedTab
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .testTag("downloads_favorites_screen"),
    ) {
        CollectionToolbar(
            navigator, downloadsViewModel::syncFromDisk, { favoritesViewModel.toggleSelectionMode() },
            favoritesState, downloadsState, controls,
        )

        CollectionTabSwitcher(
            selected = controls.selectedTab,
            downloadsCount = downloadsState.completedCount,
            activeDownloads = downloadsState.activeTransferCount,
            favoritesCount = favoritesState.totalCount,
            onSelect = { controls.selectedTab = it },
        )

        Box(modifier = Modifier.weight(1f)) {
            tabStateHolder.SaveableStateProvider(selectedTab.name) {
                when (selectedTab) {
                    CollectionTab.DOWNLOADS -> DownloadsScreen(
                        navigator = navigator,
                        siteId = siteId,
                        embedded = true,
                        collectionLayout = controls.collectionLayout,
                        viewModel = downloadsViewModel,
                    )
                    CollectionTab.FAVORITES -> FavoritesScreen(
                        navigator = navigator,
                        siteId = siteId,
                        embedded = true,
                        collectionLayout = controls.collectionLayout,
                        viewModel = favoritesViewModel,
                    )
                }
            }
        }
    }

    ClearSiteFavoritesConfirmation(controls, favoritesState, favoritesViewModel::clearSiteFavorites)
}

@Composable
private fun ClearSiteFavoritesConfirmation(
    controls: CollectionControls,
    favoritesState: FavoritesUiState,
    onConfirm: (SiteId) -> Unit,
) {
    val clearSiteId = favoritesState.siteFilter
    if (controls.showClearSiteConfirm && clearSiteId != null) {
        val label = favoritesState.siteLabels[clearSiteId] ?: clearSiteId.value
        LibraryConfirmBottomSheet(
            title = "清空「$label」的全部收藏？",
            message = "该站点的所有收藏条目将被移除，此操作不可撤销。",
            confirmLabel = "确认清空",
            onConfirm = { onConfirm(clearSiteId) },
            onDismiss = { controls.showClearSiteConfirm = false },
        )
    }
}
