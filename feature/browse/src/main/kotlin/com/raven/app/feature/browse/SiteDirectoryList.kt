package com.raven.app.feature.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenContentCrossfade
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.component.RavenErrorState
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenImage
import com.raven.app.core.designsystem.component.RavenLoadingSkeleton
import com.raven.app.core.designsystem.component.RavenScrollToTopButton
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.designsystem.theme.ravenCardSurface
import com.raven.app.core.sitespi.SitePlugin

@Composable
internal fun SiteDirectoryList(
    uiState: SiteDirectoryUiState,
    plugin: SitePlugin?,
    navigator: BrowseNavigator,
    listState: androidx.compose.foundation.lazy.LazyListState,
    onLoadNextPage: () -> Unit,
) {
    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 100.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxSize()
                .testTag("site_directory_list"),
        ) {
            items(
                items = uiState.entries,
                key = { "${it.entry.id}_${it.entry.url}" },
            ) { item ->
                DirectoryEntryCard(
                    item = item,
                    onClick = {
                        val path = uiState.parentTitle?.let { "$it / ${item.entry.title}" }
                        navigator.openDirectoryEntry(plugin, path?.let { item.entry.copy(title = it) } ?: item.entry)
                    },
                    modifier = if (LocalMotionReduced.current) Modifier else Modifier.animateItem(fadeInSpec = null),
                )
            }

            item(key = "directory_pagination_footer") {
                BrowsePaginationFooter(
                    isLoadingMore = uiState.isLoadingMore,
                    errorMessage = uiState.paginationErrorMessage,
                    hasMore = uiState.hasMore,
                    onRetry = onLoadNextPage,
                )
            }
        }
        RavenScrollToTopButton(
            listState = listState,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 18.dp, bottom = 96.dp),
        )
    }
}

@Composable
internal fun SiteDirectoryStageContent(
    uiState: SiteDirectoryUiState,
    plugin: SitePlugin?,
    navigator: BrowseNavigator,
    listState: androidx.compose.foundation.lazy.LazyListState,
    onFilterQueryChange: (String) -> Unit,
    onRefresh: () -> Unit,
    onLoadNextPage: () -> Unit,
) {
    val site = uiState.site
    val directoryStage = uiState.directoryStage()
    RavenContentCrossfade(targetState = directoryStage) { stage ->
        when (stage) {
            DirectoryStage.NoSite -> {
                RavenEmptyState(
                    title = "站点不可用",
                    message = "未找到对应站点插件。",
                )
            }
            DirectoryStage.Auth -> {
                val activeSite = site ?: return@RavenContentCrossfade
                BrowseAuthGateCard(
                    site = activeSite,
                    channelTitle = uiState.sections.firstOrNull { it.id == uiState.activeSection }?.title,
                    detailMessage = uiState.errorMessage,
                    onOpenAccount = { navigator.openSiteAccount(activeSite.id) },
                    onRefreshStatus = onRefresh,
                )
            }
            DirectoryStage.Loading -> {
                // v4.0: skeleton stays invisible for the first 200ms so <300ms loads never flash.
                RavenLoadingSkeleton(rowCount = 6, modifier = Modifier.padding(top = 12.dp))
            }
            DirectoryStage.Error -> {
                val canVerifyChallenge = site?.let {
                    com.raven.app.core.model.SiteCapability.CHALLENGE_VERIFICATION in it.capabilities
                } == true
                RavenErrorState(
                    message = uiState.errorMessage ?: "目录加载失败",
                    onRetry = onRefresh,
                    secondaryActionLabel = if (canVerifyChallenge) "打开安全验证" else null,
                    onSecondaryActionClick = if (canVerifyChallenge) {
                        {
                            val dirTarget = uiState.activeSection.takeIf { it.isNotBlank() }
                                ?.let { sec -> "https://${site.defaultHost}/$sec" }
                            navigator.openSiteChallenge(site.id, dirTarget)
                        }
                    } else null,
                )
            }
            DirectoryStage.Empty -> {
                RavenEmptyState(
                    title = if (uiState.filterQuery.isNotBlank()) "未筛选到匹配项" else "目录为空",
                    message = when {
                        uiState.filterQuery.isBlank() -> "该分类目录下暂无条目。"
                        uiState.loadedOnly -> "已加载的 ${uiState.totalLoadedCount} 个条目中没有匹配项，可清除筛选。"
                        else -> "可清除筛选关键词或点击键盘搜索尝试远程查询。"
                    },
                    icon = RavenIcons.Outlined.FolderOpen,
                    actionLabel = if (uiState.filterQuery.isNotBlank()) "清除筛选" else "重新加载",
                    onActionClick = if (uiState.filterQuery.isNotBlank()) {
                        { onFilterQueryChange("") }
                    } else {
                        onRefresh
                    },
                )
            }
            DirectoryStage.Content -> {
                SiteDirectoryList(uiState, plugin, navigator, listState, onLoadNextPage)
            }
        }
    }
}

@Composable
internal fun DirectoryEntryCard(
    item: DirectoryDisplayEntry,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val entry = item.entry
    val countLabel = entry.itemCount?.let { RavenFormatters.formatCount(it.toLong()) }?.takeIf { it.isNotEmpty() }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 58.dp)
            .ravenCardSurface()
            .ravenSpringPress()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag("directory_entry_${entry.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (entry.coverUrl.isNotBlank()) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RavenShapes.ControlShape)
                    .background(colors.surface2)
                    .border(0.5.dp, colors.hairline, RavenShapes.ControlShape),
            ) {
                RavenImage(
                    url = entry.coverUrl,
                    siteId = entry.siteId,
                    contentDescription = item.displayTitle,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = item.displayTitle,
                style = MaterialTheme.typography.titleSmall,
                color = colors.inkPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!item.secondaryCaption.isNullOrBlank()) {
                Text(
                    text = item.secondaryCaption,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.inkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (countLabel != null) {
            RavenStatusPill(text = countLabel)
        }

        Icon(
            imageVector = RavenIcons.AutoMirrored.KeyboardArrowRight,
            contentDescription = null,
            tint = colors.inkTertiary,
            modifier = Modifier.size(20.dp),
        )
    }
}

private fun SiteDirectoryUiState.directoryStage(): DirectoryStage = when {
    site == null -> DirectoryStage.NoSite
    authGateRequired -> DirectoryStage.Auth
    isLoading && entries.isEmpty() -> DirectoryStage.Loading
    errorMessage != null && entries.isEmpty() -> DirectoryStage.Error
    entries.isEmpty() -> DirectoryStage.Empty
    else -> DirectoryStage.Content
}
