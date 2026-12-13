package com.raven.app.feature.library

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.component.RavenCircularProgress
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.component.RavenTopBarStyle
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.SiteId

/** Top-bar state slice for the embedded downloads tab; owned by [LibraryHubScreen]. */
@Stable
class HubDownloadsTopBarState(
    val isSyncingDisk: Boolean,
    val selectionMode: Boolean,
    val hasItems: Boolean,
    val onToggleSelection: () -> Unit,
    val onSync: () -> Unit,
)

/** Top-bar state slice for the embedded favorites tab; owned by [LibraryHubScreen]. */
@Stable
class HubFavoritesTopBarState(
    val selectionMode: Boolean,
    val onToggleSelection: () -> Unit,
)

@Composable
internal fun LibraryHubTopBar(
    selectedTab: LibraryHubTab,
    topBarSearchAction: (@Composable () -> Unit)?,
    downloadsTopBar: HubDownloadsTopBarState?,
    favoritesTopBar: HubFavoritesTopBarState?,
    activeScrollFraction: Float,
    collectionLayout: MutableState<LibraryCollectionLayout>,
    topBarConfig: LibraryHubTopBarConfig = LibraryHubTopBarConfig(),
) {
    val colors = LocalRavenColors.current
    val resolvedTitle = resolveLibraryHubTopBarTitle(
        selectedTab = selectedTab,
        showBackButton = topBarConfig.showBackButton,
        explicitTitle = topBarConfig.explicitTitle,
        tabChangedByUser = topBarConfig.tabChangedByUser,
    )
    val backIcon: (@Composable () -> Unit)? = if (topBarConfig.showBackButton && topBarConfig.onBack != null) {
        {
            RavenIconButton(
                onClick = topBarConfig.onBack,
                modifier = Modifier.testTag("library_hub_back_button"),
                contentDescription = "返回",
            ) {
                Icon(
                    imageVector = RavenIcons.AutoMirrored.ArrowBack,
                    contentDescription = null,
                    tint = colors.inkPrimary,
                )
            }
        }
    } else {
        null
    }
    RavenTopBar(
        title = resolvedTitle,
        navigationIcon = backIcon,
        actions = {
            LibraryHubTopBarActions(
                selectedTab = selectedTab,
                topBarSearchAction = topBarSearchAction,
                downloadsTopBar = downloadsTopBar,
                favoritesTopBar = favoritesTopBar,
                collectionLayout = collectionLayout,
            )
        },
        style = RavenTopBarStyle(
            frostedFraction = activeScrollFraction,
            collapseFraction = activeScrollFraction,
            showBottomHairline = activeScrollFraction > 0.05f,
            ambientTint = colors.crimson,
            ambientGlowAlpha = 0.08f,
        ),
    )
}

@Composable
private fun LibraryHubTopBarActions(
    selectedTab: LibraryHubTab,
    topBarSearchAction: (@Composable () -> Unit)?,
    downloadsTopBar: HubDownloadsTopBarState?,
    favoritesTopBar: HubFavoritesTopBarState?,
    collectionLayout: MutableState<LibraryCollectionLayout>,
) {
    val colors = LocalRavenColors.current
    topBarSearchAction?.invoke()
    if (selectedTab == LibraryHubTab.FAVORITES || selectedTab == LibraryHubTab.DOWNLOADS) {
        LibraryCollectionLayoutButton(
            layout = collectionLayout.value,
            onToggle = { collectionLayout.value = collectionLayout.value.toggled() },
        )
    }
    if (selectedTab == LibraryHubTab.FAVORITES && favoritesTopBar != null) {
        RavenIconButton(
            onClick = favoritesTopBar.onToggleSelection,
            modifier = Modifier.testTag("favorites_multiselect_button"),
            contentDescription = "批量管理",
        ) {
            Icon(
                imageVector = if (favoritesTopBar.selectionMode) RavenIcons.Filled.CheckBox else RavenIcons.Outlined.CheckBox,
                contentDescription = null,
                tint = if (favoritesTopBar.selectionMode) colors.crimson else colors.inkPrimary,
            )
        }
    }
    if (selectedTab == LibraryHubTab.DOWNLOADS && downloadsTopBar != null) {
        DownloadsMultiSelectButton(downloadsTopBar = downloadsTopBar)
        DownloadsSyncButton(downloadsTopBar.isSyncingDisk, downloadsTopBar.onSync)
    }
}

@Composable
private fun DownloadsMultiSelectButton(downloadsTopBar: HubDownloadsTopBarState) {
    val colors = LocalRavenColors.current
    if (downloadsTopBar.hasItems || downloadsTopBar.selectionMode) {
        RavenIconButton(
            onClick = downloadsTopBar.onToggleSelection,
            modifier = Modifier.testTag("downloads_multi_select_button"),
            contentDescription = if (downloadsTopBar.selectionMode) "退出多选" else "批量整理",
        ) {
            Icon(
                imageVector = RavenIcons.Outlined.Checklist,
                contentDescription = null,
                tint = if (downloadsTopBar.selectionMode) colors.crimson else colors.inkPrimary,
            )
        }
    }
}

@Composable
internal fun ColumnScope.ShelfHubTabContent(
    selectedTab: LibraryHubTab,
    navigator: LibraryNavigator,
    siteId: SiteId?,
    localLibrary: @Composable () -> Unit,
    favoritesContent: (@Composable (LibraryCollectionLayout, (Float) -> Unit) -> Unit)?,
    downloadsContent: (@Composable (LibraryCollectionLayout, (Float) -> Unit) -> Unit)?,
    shelvesContent: @Composable () -> Unit,
    scrollSink: (Float) -> Unit,
    collectionLayout: MutableState<LibraryCollectionLayout>,
) {
    val tabStates = rememberSaveableStateHolder()
    CompositionLocalProvider(LocalLibraryHubScrollSink provides scrollSink) {
        Box(Modifier.weight(1f)) {
            tabStates.SaveableStateProvider(selectedTab.name) {
                when (selectedTab) {
                    LibraryHubTab.FAVORITES -> favoritesContent?.invoke(collectionLayout.value, scrollSink)
                    LibraryHubTab.SHELVES -> shelvesContent()
                    LibraryHubTab.DOWNLOADS -> downloadsContent?.invoke(collectionLayout.value, scrollSink)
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
}

/** 离线下载分栏顶栏的「同步磁盘」按钮。 */
@Composable
internal fun DownloadsSyncButton(syncing: Boolean, onSync: () -> Unit) {
    val colors = LocalRavenColors.current
    RavenIconButton(
        onClick = onSync,
        enabled = !syncing,
        modifier = Modifier.testTag("downloads_sync_disk_button"),
        contentDescription = if (syncing) "正在同步离线记录" else "同步磁盘离线记录",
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
