package com.raven.app.feature.browse

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.model.SiteDescriptor

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SiteFeedAuth(
    uiState: SiteFeedUiState,
    navigator: BrowseNavigator,
    onRefresh: () -> Unit,
    site: SiteDescriptor?,
) {
    val activeSite = site ?: return
    BrowseAuthGateCard(
        site = activeSite,
        channelTitle = uiState.title,
        detailMessage = uiState.errorMessage,
        onOpenAccount = { navigator.openSiteAccount(activeSite.id) },
        onRefreshStatus = onRefresh,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SiteFeedError(
    uiState: SiteFeedUiState,
    navigator: BrowseNavigator,
    onRefresh: () -> Unit,
    site: SiteDescriptor?,
) {
    BrowseSiteErrorState(
        message = uiState.errorMessage ?: "请稍后重试",
        navigator = navigator,
        onRetry = onRefresh,
        site = site,
        connectionIssue = uiState.connectionIssue,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SiteFeedEmpty(onRefresh: () -> Unit, emptySaves: Boolean = false) {
    RavenEmptyState(
        title = if (emptySaves) stringResource(R.string.browse_account_watch_later_empty) else "暂无列表内容",
        message = if (emptySaves) stringResource(R.string.browse_account_watch_later_note) else "当前分类或标签下没有匹配作品。",
        actionLabel = "重新加载",
        onActionClick = onRefresh,
    )
}
