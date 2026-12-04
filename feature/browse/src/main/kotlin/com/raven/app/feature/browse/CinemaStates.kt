package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.component.RavenErrorState
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor

/** Plugin navigation stays available while the network feed loads, fails or needs an account. */
@Composable
internal fun HomeChannelStage(
    stage: HomeStreamStage,
    uiState: HomeUiState,
    site: SiteDescriptor,
    navigator: BrowseNavigator,
    onRefresh: () -> Unit,
    modifier: Modifier,
    content: @Composable () -> Unit,
) {
    val channels: @Composable () -> Unit = {
        if (uiState.featuredSections.isNotEmpty()) HomeChannelShortcuts(site.id, uiState.featuredSections, navigator)
    }
    if (stage == HomeStreamStage.LOADING && uiState.usesCinemaLayout) {
        CinemaHomeSkeleton(channels)
        return
    }
    val showChannels = stage != HomeStreamStage.CONTENT
    Column(if (showChannels) modifier.fillMaxSize() else Modifier.fillMaxSize()) {
        if (showChannels) channels()
        when (stage) {
            HomeStreamStage.AUTH_GATE -> BrowseAuthGateCard(
                site = site,
                detailMessage = uiState.errorMessage,
                onOpenAccount = { navigator.openSiteAccount(site.id) },
                onRefreshStatus = onRefresh,
            )
            HomeStreamStage.ERROR -> HomeFeedError(uiState, site, navigator, onRefresh)
            HomeStreamStage.LOADING -> GalleryMasonrySkeleton()
            HomeStreamStage.EMPTY -> RavenEmptyState(
                title = if (uiState.isVideoHome) "暂无推荐视频" else "暂无作品",
                message = if (uiState.supportsLanguageFilter) "当前语言下暂无内容，可切换语言或下拉刷新。" else "下拉可重新刷新。",
                actionLabel = "重新加载",
                onActionClick = onRefresh,
            )
            HomeStreamStage.CONTENT -> content()
        }
    }
}

@Composable
internal fun HomeFeedError(
    uiState: HomeUiState,
    activeSite: SiteDescriptor,
    navigator: BrowseNavigator,
    onRefresh: () -> Unit,
) {
    val canVerifyChallenge = SiteCapability.CHALLENGE_VERIFICATION in activeSite.capabilities
    RavenErrorState(
        message = uiState.errorMessage.orEmpty(),
        onRetry = onRefresh,
        secondaryActionLabel = when {
            canVerifyChallenge -> "打开安全验证"
            activeSite.networkProfile.requiresAuthGate -> {
                if (activeSite.hasCapability(SiteCapability.AGE_CONFIRMATION)) {
                    stringResource(R.string.browse_age_gate_action)
                } else {
                    "前往登录"
                }
            }
            else -> null
        },
        onSecondaryActionClick = when {
            canVerifyChallenge -> { { navigator.openSiteChallenge(activeSite.id) } }
            activeSite.networkProfile.requiresAuthGate -> { { navigator.openSiteAccount(activeSite.id) } }
            else -> null
        },
    )
}

internal fun HomeUiState.homeStreamStage(empty: Boolean): HomeStreamStage = when {
    authGateRequired -> HomeStreamStage.AUTH_GATE
    isLoading && empty -> HomeStreamStage.LOADING
    errorMessage != null && empty -> HomeStreamStage.ERROR
    empty -> HomeStreamStage.EMPTY
    else -> HomeStreamStage.CONTENT
}
