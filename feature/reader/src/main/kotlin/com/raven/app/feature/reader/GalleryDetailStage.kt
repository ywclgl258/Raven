package com.raven.app.feature.reader

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import com.raven.app.core.designsystem.component.RavenContentCrossfade
import com.raven.app.core.designsystem.component.RavenErrorState
import com.raven.app.core.designsystem.component.RavenLoadingSkeleton
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteCapability
import com.raven.app.feature.reader.resolveReaderParent

@Composable
internal fun GalleryDetailStage(
    viewModel: GalleryDetailViewModel,
    navigator: ReaderNavigator,
    parent: RavenRoute.ReaderParent?,
    uiState: GalleryDetailUiState,
    detail: GalleryDetail?,
    listState: LazyListState,
    leftPaneScrollState: ScrollState,
    topBarClearance: Dp,
    stageKey: Int,
    showAllPreviewPagesState: MutableState<Boolean>,
    resolvedAmbientTintState: MutableState<Color?>,
) {
    var resolvedAmbientTint by resolvedAmbientTintState
    var showAllPreviewPages by showAllPreviewPagesState
    RavenContentCrossfade(targetState = stageKey) { stage ->
        when (stage) {
            0 -> Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = topBarClearance),
            ) {
                RavenLoadingSkeleton(rowCount = 6)
            }
            1 -> Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = topBarClearance),
            ) {
                GalleryAuthGateCard(
                    siteName = uiState.siteDisplayName,
                    message = uiState.authMessage
                        ?: "该站点需要有效登录会话后才能浏览图集，请前往账号管理完成登录或导入 Cookie。",
                    onOpenAccount = { navigator.openSiteAccount(uiState.siteId) },
                    onRetry = { viewModel.loadDetail(forceRefresh = true) },
                    modifier = Modifier.align(Alignment.TopCenter),
                )
            }
            2 -> GalleryDetailErrorState(viewModel, navigator, uiState, topBarClearance)
            else -> {
                val activeDetail = detail ?: return@RavenContentCrossfade
                GalleryDetailContent(
                    uiState = uiState,
                    detail = activeDetail,
                    listState = listState,
                    leftPaneScrollState = leftPaneScrollState,
                    topContentInset = topBarClearance,
                    onAmbientTintResolved = { tint -> resolvedAmbientTint = tint },
                    showAllPreviewPages = showAllPreviewPages,
                    onExpandAllPages = { showAllPreviewPages = true },
                    viewModel = viewModel,
                    navigation = GalleryDetailNavigation(navigator, uiState, activeDetail, resolveReaderParent(activeDetail, parent)),
                    )
                }
            }
        }
}

/** Error state for a failed or challenge-gated gallery, offering full-gallery unlock or browser fallback. */
@Composable
private fun GalleryDetailErrorState(
    viewModel: GalleryDetailViewModel,
    navigator: ReaderNavigator,
    uiState: GalleryDetailUiState,
    topBarClearance: Dp,
) {
    val supportsVerification = uiState.siteDescriptor?.hasCapability(SiteCapability.CHALLENGE_VERIFICATION) == true
    Box(modifier = Modifier.fillMaxSize().padding(top = topBarClearance)) {
        RavenErrorState(
            title = "图集加载失败",
            message = uiState.errorMessage ?: "无法获取图集详情，请检查网络或重试。",
            onRetry = { viewModel.loadDetail(forceRefresh = true) },
            secondaryActionLabel = when {
                supportsVerification -> "解锁完整图集"
                uiState.challengeRequired -> "用浏览器打开"
                else -> null
            },
            onSecondaryActionClick = if (supportsVerification) {
                { navigator.openGalleryUnlock(uiState.siteId, uiState.url) }
            } else if (uiState.challengeRequired) {
                { navigator.openSiteChallenge(uiState.siteId, uiState.url) }
            } else null,
        )
    }
}
