package com.raven.app.feature.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.component.RavenBackAction
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.component.RavenExpandableSearchTopBar
import com.raven.app.core.designsystem.component.RavenFilterChipRow
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenPullToRefreshBox
import com.raven.app.core.designsystem.component.RavenSearchTopBarState
import com.raven.app.core.designsystem.component.RavenSearchTopBarStyle
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.component.ravenDismissImeOnScroll
import com.raven.app.core.designsystem.component.rememberRavenTopBarScrollFraction
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.sitespi.SitePlugin
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SiteDirectoryHeader(
    uiState: SiteDirectoryUiState,
    navigator: BrowseNavigator,
    onSelectSection: (String) -> Unit,
    onFilterQueryChange: (String) -> Unit,
    onSubmitRemoteFilter: () -> Unit,
    activeSectionTitle: String,
    topBarScrollFraction: Float,
    effectiveSearchExpanded: Boolean,
    userExpanded: MutableState<Boolean>,
) {
    val colors = LocalRavenColors.current
    RavenExpandableSearchTopBar(
        state = RavenSearchTopBarState(
            title = activeSectionTitle,
            subtitle = uiState.site?.displayName,
            searchQuery = uiState.filterQuery,
            onSearchQueryChange = onFilterQueryChange,
            searchExpanded = effectiveSearchExpanded,
            onSearchExpandedChange = { userExpanded.value = it },
            searchPlaceholder = if (uiState.loadedOnly) {
                "在已加载的 ${uiState.totalLoadedCount} 个条目中查找"
            } else "在已加载的目录中筛选（支持中文标签）…",
            onSearch = { onSubmitRemoteFilter() },
        ),
        style = RavenSearchTopBarStyle(
            frostedFraction = topBarScrollFraction,
            showBottomHairline = false,
            navigationIcon = {
                RavenIconButton(
                    onClick = navigator::navigateBack,
                    modifier = Modifier.testTag("site_directory_back_button"),
                    contentDescription = "返回",
                ) {
                    Icon(
                        imageVector = RavenIcons.AutoMirrored.ArrowBack,
                        contentDescription = null,
                        tint = colors.inkPrimary,
                    )
                }
            },
        ),
    )

    if (uiState.sections.size > 1) {
        RavenFilterChipRow(
            items = uiState.sections,
            selectedItem = uiState.sections.firstOrNull { it.id == uiState.activeSection },
            labelProvider = { it.title },
            onItemSelected = { onSelectSection(it.id) },
            keyProvider = { it.id },
            contentPadding = PaddingValues(horizontal = 16.dp),
            modifier = Modifier.padding(bottom = 4.dp),
        )
    }
}

@Composable
fun SiteDirectoryScreen(
    route: RavenRoute.SiteDirectory,
    navigator: BrowseNavigator,
    modifier: Modifier = Modifier,
    viewModel: SiteDirectoryViewModel = koinViewModel(
        key = "site_directory_${route.siteId}_${route.section}",
        parameters = { parametersOf(route) },
    ),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    SiteDirectoryScreenContent(
        uiState = uiState,
        plugin = viewModel.plugin,
        navigator = navigator,
        onSelectSection = viewModel::selectSection,
        onFilterQueryChange = viewModel::updateFilterQuery,
        onSubmitRemoteFilter = viewModel::submitRemoteFilter,
        onRefresh = viewModel::refresh,
        onLoadNextPage = viewModel::loadNextPage,
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SiteDirectoryScreenContent(
    uiState: SiteDirectoryUiState,
    plugin: SitePlugin?,
    navigator: BrowseNavigator,
    onSelectSection: (String) -> Unit,
    onFilterQueryChange: (String) -> Unit,
    onSubmitRemoteFilter: () -> Unit,
    onRefresh: () -> Unit,
    onLoadNextPage: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (plugin != null && plugin.directorySource == null) {
        UnsupportedDirectory(plugin.descriptor, navigator, modifier)
        return
    }
    val colors = LocalRavenColors.current
    val listState = rememberLazyListState()
    val topBarScrollFraction by rememberRavenTopBarScrollFraction(listState, thresholdDp = 56.dp)
    val userExpanded = rememberSaveable { mutableStateOf(false) }
    val effectiveSearchExpanded = userExpanded.value || uiState.filterQuery.isNotBlank()

    LaunchedEffect(listState, uiState.hasMore, uiState.isLoadingMore, uiState.paginationErrorMessage, uiState.entries.size) {
        snapshotFlow {
            val total = listState.layoutInfo.totalItemsCount
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            total > 0 && lastVisible >= total - 4
        }
            .distinctUntilChanged()
            .filter { it }
            .collect {
                if (uiState.hasMore && !uiState.isLoadingMore && uiState.paginationErrorMessage == null) {
                    onLoadNextPage()
                }
            }
    }

    val activeSectionTitle = uiState.sections
        .firstOrNull { it.id == uiState.activeSection }
        ?.title
        ?: uiState.parentTitle?.let { "系列 / $it / 角色" }
        ?: "目录索引"

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .testTag("browse_site_directory_screen"),
    ) {
        SiteDirectoryHeader(
            uiState, navigator, onSelectSection, onFilterQueryChange, onSubmitRemoteFilter,
            activeSectionTitle, topBarScrollFraction, effectiveSearchExpanded, userExpanded,
        )

        HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)

        RavenPullToRefreshBox(
            isRefreshing = uiState.isRefreshing,
            onRefresh = onRefresh,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .ravenDismissImeOnScroll(),
        ) {
            SiteDirectoryStageContent(
                uiState = uiState,
                plugin = plugin,
                navigator = navigator,
                listState = listState,
                onFilterQueryChange = onFilterQueryChange,
                onRefresh = onRefresh,
                onLoadNextPage = onLoadNextPage,
            )
        }
    }
}

@Composable
private fun UnsupportedDirectory(site: SiteDescriptor, navigator: BrowseNavigator, modifier: Modifier) {
    Column(modifier.fillMaxSize().background(LocalRavenColors.current.canvas).testTag("browse_site_directory_screen")) {
        RavenTopBar(
            title = "目录索引",
            subtitle = site.displayName,
            navigationIcon = { RavenBackAction(onClick = navigator::navigateBack) },
        )
        RavenEmptyState(
            title = "本站暂无目录索引",
            message = "可在站点频道里浏览现有分类和榜单。",
            icon = RavenIcons.Outlined.FolderOpen,
            actionLabel = "查看站点频道",
            onActionClick = { navigator.openSiteFunctions(site.id) },
        )
    }
}
