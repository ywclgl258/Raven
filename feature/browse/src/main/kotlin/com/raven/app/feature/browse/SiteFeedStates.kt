package com.raven.app.feature.browse

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.component.RavenErrorState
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
    val canVerifyChallenge = site?.let {
        com.raven.app.core.model.SiteCapability.CHALLENGE_VERIFICATION in it.capabilities
    } == true
    RavenErrorState(
        message = uiState.errorMessage ?: "加载失败，请重试",
        onRetry = onRefresh,
        secondaryActionLabel = if (canVerifyChallenge) "打开安全验证" else null,
        onSecondaryActionClick = if (canVerifyChallenge) {
            { navigator.openSiteChallenge(site.id) }
        } else null,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SiteFeedEmpty(onRefresh: () -> Unit) {
    RavenEmptyState(
        title = "暂无列表内容",
        message = "当前分类或标签下没有匹配作品。",
        actionLabel = "重新加载",
        onActionClick = onRefresh,
    )
}
