package com.raven.app.feature.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.key
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.raven.app.core.designsystem.component.RavenButton
import com.raven.app.core.designsystem.component.RavenButtonEmphasis
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenButtonTone
import com.raven.app.core.designsystem.component.RavenInlineBanner
import com.raven.app.core.designsystem.component.RavenSnackbarHost
import com.raven.app.core.designsystem.component.RavenSnackbarTone
import com.raven.app.core.designsystem.component.RavenTutorialStep
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor

@Composable
internal fun BoxScope.HomeActionMessage(
    actionMessage: BrowseActionMessage?,
    onDismissActionMessage: (Long) -> Unit,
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
    actionMessage: BrowseActionMessage?,
    onDismissActionMessage: (Long) -> Unit,
) {
    val colors = LocalRavenColors.current
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .testTag("browse_home_screen"),
    ) {
        HomeActionMessage(actionMessage, onDismissActionMessage)
        if (activeSite == null) {
            BrowseSiteAvailability(uiState.isLoading, navigator::openSettings)
        } else {
            HomeStreamScope(uiState) {
                if (uiState.usesCinemaLayout) {
                    CinemaVideoHome(uiState, activeSite, navigator, feed, snackbarHostState, safeCoverMode, onToggleSafeCoverMode)
                } else {
                    GalleryMasonryHome(uiState, activeSite, navigator, feed, snackbarHostState, safeCoverMode, onToggleSafeCoverMode)
                }
            }
        }
        RavenSnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier.align(Alignment.BottomCenter),
            toneResolver = { data ->
                if (data.visuals.message.startsWith("加载失败")) RavenSnackbarTone.ERROR else RavenSnackbarTone.WARNING
            },
        )
    }
}

@Composable
private fun HomeStreamScope(state: HomeUiState, content: @Composable () -> Unit) {
    val kind = state.mediaKind
    if (kind == null || state.isIncognito) {
        key(state.homeSession, kind) { content() }
    } else {
        key(state.homeSession) {
            rememberSaveableStateHolder().SaveableStateProvider(kind.name, content)
        }
    }
}

/** Home 信息流与教学动作集合。 */
@Immutable
data class HomeFeedActions(
    val onOpenSiteSwitcher: () -> Unit,
    val onRefresh: () -> Unit,
    val onLoadNextPage: () -> Unit,
    val onDismissTutorial: () -> Unit,
    val onDismissRestoredPosition: () -> Unit,
    val onItemLongClick: (MediaItem) -> Unit,
    val onSaveBrowsePosition: (workId: String, throughPage: Int, shelfId: String) -> Unit,
    val onSelectLanguage: (ComicLanguage) -> Unit,
    val onToggleWatchLater: (MediaItem) -> Unit,
    val onSelectMediaKind: (MediaKind) -> Unit = {},
    val onCompleteHomeTutorial: () -> Unit = {},
    val onSkipAllTutorials: () -> Unit = {},
)

@Composable
internal fun HomeSiteSwitcher(
    uiState: HomeUiState,
    actions: SiteSwitcherActions,
    showSiteSwitcher: MutableState<Boolean>,
    activeSite: SiteDescriptor?,
    safeCoverMode: Boolean,
) {
    if (showSiteSwitcher.value && activeSite != null) {
        SiteSwitcherSheet(
            state = SiteSwitcherState(
                sites = uiState.allSites,
                activeSiteId = activeSite.id,
                pinnedSiteIds = uiState.pinnedSiteIds,
                siteOpenCounts = uiState.siteOpenCounts,
                startupDefaultSiteId = uiState.startupDefaultSiteId,
                dynamicSiteSorting = uiState.dynamicSiteSorting,
                safeCoverMode = safeCoverMode,
            ),
            actions = actions,
            onDismissRequest = { showSiteSwitcher.value = false },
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
    val target = actionTargetItem.value
    BrowseMediaSheet(
        media = media,
        target = target,
        site = uiState.activeSite,
        navigator = navigator,
        watchLaterKeys = uiState.watchLaterKeys,
        onDismiss = { actionTargetItem.value = null },
        onOpen = { navigator.openMedia(it) },
        onSearchSimilar = { tagSlug ->
            navigator.openHomeSearch(target?.siteId, uiState.searchKind, tagSlug)
        },
    )
}

/**
 * 首次进入首页的非阻断内联引导：与信息流同屏共存，可随时关闭；
 * 完整功能指南保留在设置页，这里只保留两条要点。
 */
@Composable
internal fun HomeTutorial(
    uiState: HomeUiState,
    feed: HomeFeedActions,
    modifier: Modifier = Modifier,
) {
    if (!uiState.showHomeInlineGuide) return
    val steps = homeTutorialSteps(uiState.allSites.size)
    RavenInlineBanner(
        title = "欢迎使用 Raven",
        message = steps.joinToString("\n") { "· ${it.title}：${it.description}" },
        icon = steps.first().icon,
        messageMaxLines = 6,
        modifier = modifier.testTag("home_inline_tutorial"),
        action = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RavenButton(
                    text = "知道了",
                    onClick = {
                        feed.onDismissTutorial()
                        feed.onCompleteHomeTutorial()
                    },
                    emphasis = RavenButtonEmphasis.Medium,
                    tone = RavenButtonTone.Brand,
                    size = RavenButtonSize.Small,
                    modifier = Modifier.testTag("home_tutorial_complete"),
                )
                RavenButton(
                    text = "跳过全部引导",
                    onClick = {
                        feed.onDismissTutorial()
                        feed.onSkipAllTutorials()
                    },
                    emphasis = RavenButtonEmphasis.Low,
                    tone = RavenButtonTone.Neutral,
                    size = RavenButtonSize.Small,
                    modifier = Modifier.testTag("home_tutorial_skip_all"),
                )
            }
        },
    )
}

/** 首页首次进入引导的两条要点文案。 */
private fun homeTutorialSteps(siteCount: Int): List<RavenTutorialStep> = listOf(
    RavenTutorialStep(
        title = "顶部胶囊切换 $siteCount 个站点",
        description = "视频 · 漫画 · 写真 · 音声",
        icon = RavenIcons.Outlined.GridView,
    ),
    RavenTutorialStep(
        title = "右下角回顶按钮回到页首",
        description = "长列表滚动到底后出现",
        icon = RavenIcons.Outlined.VerticalAlignTop,
    ),
)

/** 首页首次进入内联引导是否可见。 */
internal val HomeUiState.showHomeInlineGuide: Boolean
    get() = showHomeTutorial && !isLoading
