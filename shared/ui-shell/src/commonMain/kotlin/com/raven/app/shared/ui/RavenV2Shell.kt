package com.raven.app.shared.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import com.raven.app.shared.bridge.RavenCoreBridge
import com.raven.app.shared.bridge.port.FileSystemPort
import com.raven.app.shared.browse.data.BridgeBrowseGateway
import com.raven.app.shared.browse.model.BrowseCardItem
import com.raven.app.shared.browse.state.BrowseStateHolder
import com.raven.app.shared.browse.ui.BrowseActions
import com.raven.app.shared.browse.ui.BrowseScreen
import com.raven.app.shared.designsystem.component.RavenIcon
import com.raven.app.shared.designsystem.component.RavenNavDestination
import com.raven.app.shared.designsystem.component.RavenNavigationScaffold
import com.raven.app.shared.designsystem.component.RavenPrimaryButton
import com.raven.app.shared.designsystem.component.RavenStatusPill
import com.raven.app.shared.designsystem.component.RavenStatusTone
import com.raven.app.shared.designsystem.component.RavenSurfaceCard
import com.raven.app.shared.designsystem.component.RavenTextButton
import com.raven.app.shared.designsystem.icon.RavenIcons
import com.raven.app.shared.designsystem.theme.LocalRavenColors
import com.raven.app.shared.designsystem.theme.RavenSpacing
import com.raven.app.shared.designsystem.theme.RavenTheme
import com.raven.app.shared.library.data.BridgeLibraryGateway
import com.raven.app.shared.library.model.LibraryTab
import com.raven.app.shared.library.state.LibraryStateHolder
import com.raven.app.shared.library.ui.LibraryRoute
import com.raven.app.shared.reader.model.ReaderChapterItem
import com.raven.app.shared.reader.model.ReaderPageItem
import com.raven.app.shared.reader.model.ReaderWorkDetail
import com.raven.app.shared.reader.state.ReaderGateway
import com.raven.app.shared.reader.state.ReaderStateHolder
import com.raven.app.shared.reader.ui.ReaderActions
import com.raven.app.shared.reader.ui.ReaderScreen
import com.raven.app.shared.settings.data.BridgeSettingsGateway
import com.raven.app.shared.settings.state.SettingsStateHolder
import com.raven.app.shared.settings.ui.SettingsRoute

/** Top-level destinations shared across Android and Windows v2 shells. */
enum class RavenTopTab(val label: String) {
    BROWSE("浏览"),
    LIBRARY("片库"),
    DOWNLOADS("下载"),
    SETTINGS("设置"),
}

private class ShellReaderGateway(
    private val selectedProvider: () -> BrowseCardItem?,
) : ReaderGateway {
    override suspend fun loadWork(siteId: String, workId: String, chapterId: String?): ReaderWorkDetail {
        val card = selectedProvider()
        val cover = card?.coverUrl.orEmpty()
        val title = card?.title ?: workId
        val pages = if (cover.isNotBlank()) {
            listOf(ReaderPageItem(index = 0, url = cover))
        } else {
            emptyList()
        }
        return ReaderWorkDetail(
            siteId = siteId,
            workId = workId,
            title = title,
            chapters = listOf(ReaderChapterItem(id = "default", title = title, order = 0, pageCount = pages.size)),
            activeChapterId = chapterId ?: "default",
            pages = pages,
        )
    }

    override suspend fun loadChapterPages(siteId: String, workId: String, chapterId: String): List<ReaderPageItem> =
        loadWork(siteId, workId, chapterId).pages

    override suspend fun saveProgress(siteId: String, workId: String, chapterId: String, pageIndex: Int) = Unit
}

/**
 * Unified Raven v2 multiplatform shell wiring Browse, Reader, Library/Downloads, and Settings
 * inside the mandatory HarmonyOS v5.0 [RavenTheme] and [RavenNavigationScaffold].
 */
@Composable
fun RavenV2Shell(
    bridge: RavenCoreBridge,
    fileSystemPort: FileSystemPort,
    imageLoader: ImageLoader,
    activeTab: RavenTopTab,
    onSelectTab: (RavenTopTab) -> Unit,
    modifier: Modifier = Modifier,
    bossKeyLocked: Boolean = false,
    onUnlockBossKey: () -> Unit = {},
    statusBanner: String? = null,
    onDismissBanner: () -> Unit = {},
    desktopTitleBar: (@Composable () -> Unit)? = null,
    onOpenSiteAuth: ((String) -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    var activeReaderCard by remember { mutableStateOf<BrowseCardItem?>(null) }

    val browseHolder = remember(bridge, scope) {
        BrowseStateHolder(BridgeBrowseGateway(bridge), scope).also { it.initialize() }
    }
    val readerHolder = remember(scope) {
        ReaderStateHolder(ShellReaderGateway { activeReaderCard }, scope)
    }
    val libraryHolder = remember(bridge, scope) {
        LibraryStateHolder(BridgeLibraryGateway(bridge), scope)
    }
    val settingsHolder = remember(bridge, fileSystemPort, scope) {
        SettingsStateHolder(BridgeSettingsGateway(bridge, fileSystemPort), scope)
    }
    val settingsState by settingsHolder.state.collectAsState()

    LaunchedEffect(activeTab) {
        when (activeTab) {
            RavenTopTab.DOWNLOADS -> libraryHolder.selectTab(LibraryTab.DOWNLOADS)
            RavenTopTab.LIBRARY -> {
                if (libraryHolder.state.value.activeTab == LibraryTab.DOWNLOADS) {
                    libraryHolder.selectTab(LibraryTab.FAVORITES)
                }
            }
            else -> Unit
        }
    }

    RavenTheme(
        themeMode = settingsState.general.themeMode,
        reduceMotion = settingsState.general.reduceMotion,
        reduceTransparency = settingsState.general.reduceTransparency,
    ) {
        val colors = LocalRavenColors.current
        Column(modifier = modifier.fillMaxSize().background(colors.canvas)) {
            desktopTitleBar?.invoke()
            if (bossKeyLocked) {
                BossKeyPrivacyVeil(onUnlock = onUnlockBossKey)
            } else {
                statusBanner?.let { message ->
                    StatusBannerBar(message = message, onDismiss = onDismissBanner)
                }
                ShellMainContent(
                    activeTab = activeTab,
                    onSelectTab = onSelectTab,
                    activeReaderCard = activeReaderCard,
                    onOpenReader = { card ->
                        activeReaderCard = card
                        readerHolder.loadWork(card.siteId, card.id)
                    },
                    onCloseReader = { activeReaderCard = null },
                    browseHolder = browseHolder,
                    readerHolder = readerHolder,
                    libraryHolder = libraryHolder,
                    settingsHolder = settingsHolder,
                    imageLoader = imageLoader,
                    onOpenSiteAuth = onOpenSiteAuth,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun ShellMainContent(
    activeTab: RavenTopTab,
    onSelectTab: (RavenTopTab) -> Unit,
    activeReaderCard: BrowseCardItem?,
    onOpenReader: (BrowseCardItem) -> Unit,
    onCloseReader: () -> Unit,
    browseHolder: BrowseStateHolder,
    readerHolder: ReaderStateHolder,
    libraryHolder: LibraryStateHolder,
    settingsHolder: SettingsStateHolder,
    imageLoader: ImageLoader,
    onOpenSiteAuth: ((String) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val destinations = remember {
        listOf(
            RavenNavDestination(RavenTopTab.BROWSE.name, RavenTopTab.BROWSE.label, RavenIcons.Home),
            RavenNavDestination(RavenTopTab.LIBRARY.name, RavenTopTab.LIBRARY.label, RavenIcons.Library),
            RavenNavDestination(RavenTopTab.DOWNLOADS.name, RavenTopTab.DOWNLOADS.label, RavenIcons.Downloads),
            RavenNavDestination(RavenTopTab.SETTINGS.name, RavenTopTab.SETTINGS.label, RavenIcons.Settings),
        )
    }

    RavenNavigationScaffold(
        destinations = destinations,
        selectedId = activeTab.name,
        onSelect = { id ->
            val next = RavenTopTab.entries.firstOrNull { it.name == id } ?: return@RavenNavigationScaffold
            if (next != RavenTopTab.BROWSE) onCloseReader()
            onSelectTab(next)
        },
        modifier = modifier,
    ) {
        when {
            activeTab == RavenTopTab.BROWSE && activeReaderCard != null -> {
                ReaderHostPane(readerHolder, imageLoader, onCloseReader)
            }
            activeTab == RavenTopTab.BROWSE -> {
                BrowseHostPane(browseHolder, imageLoader, onOpenReader)
            }
            activeTab == RavenTopTab.LIBRARY || activeTab == RavenTopTab.DOWNLOADS -> {
                LibraryRoute(stateHolder = libraryHolder)
            }
            else -> {
                SettingsRouteWithAuth(settingsHolder, browseHolder.uiState.value.activeSiteId, onOpenSiteAuth)
            }
        }
    }
}

@Composable
private fun BrowseHostPane(
    holder: BrowseStateHolder,
    imageLoader: ImageLoader,
    onOpenReader: (BrowseCardItem) -> Unit,
) {
    val state by holder.uiState.collectAsState()
    val actions = remember(holder, onOpenReader) {
        BrowseActions(
            onSelectSite = holder::selectSite,
            onQueryChange = holder::updateQuery,
            onSubmitSearch = holder::submitSearch,
            onApplyFilter = holder::applyFilter,
            onClearFilters = holder::clearFilters,
            onOpenFilterSheet = { holder.setFilterSheetOpen(true) },
            onDismissFilterSheet = { holder.setFilterSheetOpen(false) },
            onRefresh = holder::refresh,
            onRetry = holder::retry,
            onLoadNextPage = holder::loadNextPage,
            onItemClick = onOpenReader,
            onToggleFavorite = holder::toggleFavorite,
        )
    }
    BrowseScreen(state = state, imageLoader = imageLoader, actions = actions)
}

@Composable
private fun ReaderHostPane(
    holder: ReaderStateHolder,
    imageLoader: ImageLoader,
    onBack: () -> Unit,
) {
    val state by holder.uiState.collectAsState()
    val actions = remember(holder, onBack) {
        ReaderActions(
            onBack = onBack,
            onRetry = holder::retry,
            onToggleHud = holder::toggleHud,
            onKeyAction = holder::handleReaderKey,
            onNextSlot = holder::nextSlot,
            onPreviousSlot = holder::previousSlot,
            onVisiblePageChanged = holder::onVisiblePageChanged,
            onZoomIn = holder::zoomIn,
            onZoomOut = holder::zoomOut,
            onResetZoom = holder::resetZoom,
            onOpenPreferences = { holder.setPreferencesSheetOpen(true) },
            onDismissPreferences = { holder.setPreferencesSheetOpen(false) },
            onUpdatePreferences = holder::updatePreferences,
            onOpenChapters = { holder.setChaptersSheetOpen(true) },
            onDismissChapters = { holder.setChaptersSheetOpen(false) },
            onSelectChapter = holder::selectChapter,
        )
    }
    ReaderScreen(state = state, imageLoader = imageLoader, actions = actions)
}

@Composable
private fun SettingsRouteWithAuth(
    settingsHolder: SettingsStateHolder,
    activeSiteId: String?,
    onOpenSiteAuth: ((String) -> Unit)?,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        if (onOpenSiteAuth != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = RavenSpacing.GridRow, vertical = RavenSpacing.Tight),
                horizontalArrangement = Arrangement.End,
            ) {
                RavenTextButton(
                    text = "站点隔离登录",
                    onClick = { onOpenSiteAuth(activeSiteId ?: "ehentai") },
                )
            }
        }
        SettingsRoute(stateHolder = settingsHolder, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun StatusBannerBar(message: String, onDismiss: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = RavenSpacing.GridRow, vertical = RavenSpacing.Tight),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RavenStatusPill(text = message, tone = RavenStatusTone.BRAND, modifier = Modifier.weight(1f, fill = false))
        RavenTextButton(text = "关闭", onClick = onDismiss)
    }
}

@Composable
private fun BossKeyPrivacyVeil(onUnlock: () -> Unit) {
    val colors = LocalRavenColors.current
    Box(
        modifier = Modifier.fillMaxSize().background(colors.canvas),
        contentAlignment = Alignment.Center,
    ) {
        RavenSurfaceCard(
            bordered = true,
            modifier = Modifier.widthIn(max = 360.dp).padding(RavenSpacing.GridRow),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(RavenSpacing.Item),
            ) {
                RavenIcon(RavenIcons.Lock, contentDescription = null, tint = colors.brandText, size = 36.dp)
                Text(text = "工作区已隐藏", style = MaterialTheme.typography.titleMedium, color = colors.inkPrimary)
                Text(
                    text = "按 Ctrl+Shift+B / Alt+B 或点击下方按钮恢复显示",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.inkSecondary,
                )
                RavenPrimaryButton(text = "恢复显示", onClick = onUnlock)
            }
        }
    }
}
