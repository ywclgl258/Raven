package com.raven.app.feature.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.raven.app.core.designsystem.component.RavenContentCrossfade
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.component.RavenFeatureTutorialDialog
import com.raven.app.core.designsystem.component.RavenTutorialStep
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteDescriptor

@Composable
internal fun BoxScope.HomeActionMessage(
    actionMessage: String?,
    onDismissActionMessage: () -> Unit,
) {
    if (actionMessage != null) {
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .zIndex(2f),
        ) {
            BrowseActionMessageBanner(
                message = actionMessage,
                onDismiss = onDismissActionMessage,
            )
        }
    }
}

@Composable
internal fun HomeDestination(
    uiState: HomeUiState,
    navigator: BrowseNavigator,
    modifier: Modifier,
    feed: HomeFeedActions,
    activeSite: SiteDescriptor?,
    snackbarHostState: SnackbarHostState,
    safeCoverMode: Boolean,
    onToggleSafeCoverMode: (() -> Unit)?,
    actionMessage: String?,
    onDismissActionMessage: () -> Unit,
) {
    val colors = LocalRavenColors.current
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .testTag("browse_home_screen"),
    ) {
        val homeStageKey = when {
            activeSite == null -> "none"
            uiState.usesCinemaLayout -> "video"
            else -> "gallery"
        }
        HomeActionMessage(actionMessage, onDismissActionMessage)
        RavenContentCrossfade(targetState = homeStageKey) { stage ->
            when (stage) {
                "none" -> {
                    Box(modifier = Modifier.fillMaxSize()) {
                        RavenEmptyState(
                            title = "暂无可见站点",
                            message = "可在设置中查看站点的可见性。",
                            modifier = Modifier.align(Alignment.Center),
                        )
                    }
                }
                "video" -> {
                    val site = activeSite ?: return@RavenContentCrossfade
                    CinemaVideoHome(
                        uiState, site, navigator, feed, snackbarHostState, safeCoverMode, onToggleSafeCoverMode,
                    )
                }
                else -> {
                    val site = activeSite ?: return@RavenContentCrossfade
                    GalleryMasonryHome(
                        uiState, site, navigator, feed, snackbarHostState, safeCoverMode, onToggleSafeCoverMode,
                    )
                }
            }
        }
        androidx.compose.material3.SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 16.dp),
        )
    }
}

internal class HomeFeedActions(
    val onOpenSiteSwitcher: () -> Unit,
    val onRefresh: () -> Unit,
    val onLoadNextPage: () -> Unit,
    val onDismissTutorial: () -> Unit,
    val onDismissRestoredPosition: () -> Unit,
    val onItemLongClick: (MediaItem) -> Unit,
    val onSaveBrowsePosition: (workId: String, throughPage: Int, shelfId: String) -> Unit,
    val onSelectLanguage: (ComicLanguage) -> Unit,
    val onToggleWatchLater: (MediaItem) -> Unit,
)

@Composable
internal fun HomeSiteSwitcher(
    uiState: HomeUiState,
    sites: BrowseSiteActions,
    showSiteSwitcher: MutableState<Boolean>,
    activeSite: SiteDescriptor?,
    safeCoverMode: Boolean,
    onToggleSafeCoverMode: (() -> Unit)?,
) {
    if (showSiteSwitcher.value && activeSite != null) {
        SiteSwitcherSheet(
            sites = uiState.allSites,
            activeSiteId = activeSite.id,
            pinnedSiteIds = uiState.pinnedSiteIds,
            siteOpenCounts = uiState.siteOpenCounts,
            startupDefaultSiteId = uiState.startupDefaultSiteId,
            dynamicSiteSorting = uiState.dynamicSiteSorting,
            onDynamicSiteSortingChange = sites.onSetDynamicSiteSorting,
            onReorderPinnedSites = sites.onReorderPinnedSites,
            onSelectStartupDefaultSite = sites.onSelectStartupDefaultSite,
            onSelectSite = sites.onSelectSite,
            onTogglePinSite = sites.onTogglePinSite,
            onDismissRequest = { showSiteSwitcher.value = false },
            safeCoverMode = safeCoverMode,
            onToggleSafeCoverMode = onToggleSafeCoverMode,
        )
    }
}

@Composable
internal fun HomeMediaSheet(
    uiState: HomeUiState,
    navigator: BrowseNavigator,
    media: BrowseCardActions,
    actionTargetItem: MutableState<MediaItem?>,
) {
    BrowseMediaSheet(
        media = media,
        target = actionTargetItem.value,
        watchLaterKeys = uiState.watchLaterKeys,
        onDismiss = { actionTargetItem.value = null },
        onOpen = { navigator.openMedia(it) },
        onSearchSimilar = { tagSlug ->
            navigator.openSearch(initialQuery = tagSlug, crossSite = false)
        },
    )
}

@Composable
internal fun HomeTutorial(
    uiState: HomeUiState,
    feed: HomeFeedActions,
    onCompleteHomeTutorial: () -> Unit,
    onSkipAllTutorials: () -> Unit,
) {
    if (uiState.showHomeTutorial && !uiState.isLoading) {
        val siteCount = uiState.allSites.size
        RavenFeatureTutorialDialog(
            featureTitle = "欢迎使用 Raven",
            steps = listOf(
                RavenTutorialStep(
                    badge = "多站切换",
                    title = "左上角快速切换站点",
                    description = "点击顶部站点胶囊可在 $siteCount 个视频、漫画、写真与音声站点间即时切换，并支持常用站点置顶与自定义启动默认站。",
                    icon = RavenIcons.Outlined.GridView,
                ),
                RavenTutorialStep(
                    badge = "顺滑浏览",
                    title = "下滑自动弹出回顶按钮",
                    description = "任意长列表向下滑动时，右下角会弹性弹出「回到顶部」按钮，一键平滑回到页首，回到顶部后自动隐藏。",
                    icon = RavenIcons.Outlined.VerticalAlignTop,
                ),
            ),
            onComplete = {
                feed.onDismissTutorial()
                onCompleteHomeTutorial()
            },
            onSkipAll = {
                feed.onDismissTutorial()
                onSkipAllTutorials()
            },
        )
    }
}
