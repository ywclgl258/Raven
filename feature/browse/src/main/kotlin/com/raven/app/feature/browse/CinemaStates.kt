package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.component.RavenErrorState
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor

@Composable
internal fun CinemaErrorState(
    actions: HomeFeedActions,
    uiState: HomeUiState,
    activeSite: SiteDescriptor,
    navigator: BrowseNavigator,
) {
    CinemaStateFrame {
        HomeFeedError(uiState, activeSite, navigator, actions.onRefresh)
    }
}

@Composable
internal fun CinemaEmptyState(
    actions: HomeFeedActions,
    uiState: HomeUiState,
    activeSite: SiteDescriptor,
    navigator: BrowseNavigator,
    isAudioSite: Boolean,
) {
    CinemaStateFrame {
        if (uiState.filteredOutCount > 0 && uiState.hasMore) {
            FilteredEmptyWithMoreState(
                filteredOutCount = uiState.filteredOutCount,
                isLoadingMore = uiState.isLoadingMore,
                onLoadNextPage = actions.onLoadNextPage,
                onManageBlockedTerms = { navigator.openBlockedTerms(activeSite.id) },
            )
        } else {
            RavenEmptyState(
                title = if (isAudioSite) "暂无推荐音声" else "暂无推荐视频",
                message = "当前筛选或屏蔽词过滤后暂无可展示内容，下拉可重新刷新。",
                actionLabel = "重新加载",
                onActionClick = actions.onRefresh,
            )
        }
    }
}

@Composable
internal fun CinemaStateFrame(content: @Composable () -> Unit) {
    Column(modifier = Modifier.fillMaxSize().statusBarsPadding().padding(top = 64.dp)) { content() }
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
