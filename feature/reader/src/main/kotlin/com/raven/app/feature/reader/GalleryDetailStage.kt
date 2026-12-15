package com.raven.app.feature.reader

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenContentCrossfade
import com.raven.app.core.designsystem.component.RavenErrorState
import com.raven.app.core.designsystem.component.RavenLoadingSkeleton
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteCapability

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GalleryDetailStage(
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
    actions: GalleryDetailActions,
) {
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
                    onRetry = actions.loadActions.loadDetail,
                    modifier = Modifier.align(Alignment.TopCenter),
                )
            }
            2 -> GalleryDetailErrorState(navigator, uiState, topBarClearance, actions.loadActions.loadDetail)
            else -> {
                val activeDetail = detail ?: return@RavenContentCrossfade
                var picking by rememberSaveable(uiState.siteId.value, uiState.mediaId) { mutableStateOf(false) }
                val navigation = GalleryDetailNavigation(
                    navigator, uiState, activeDetail, resolveReaderParent(activeDetail, parent),
                    onAskChapterPick = { picking = true },
                )
                GalleryDetailContent(
                    uiState = uiState,
                    detail = activeDetail,
                    listState = listState,
                    leftPaneScrollState = leftPaneScrollState,
                    topContentInset = topBarClearance,
                    onAmbientTintResolved = { tint -> resolvedAmbientTintState.value = tint },
                    showAllPreviewPages = showAllPreviewPagesState.value,
                    onExpandAllPages = { showAllPreviewPagesState.value = true },
                    navigation = navigation,
                    actions = actions,
                )
                if (picking) {
                    RavenBottomSheet(onDismissRequest = { picking = false }, title = "选择章节继续") {
                        GalleryDetailChapterPicker(uiState, activeDetail, actions.loadActions.refreshChapters) { chapter ->
                            picking = false
                            navigation.openChapter(chapter)
                        }
                    }
                }
            }
        }
    }
}

/** Error state for a failed or challenge-gated gallery, offering full-gallery unlock or browser fallback. */
@Composable
private fun GalleryDetailErrorState(
    navigator: ReaderNavigator,
    uiState: GalleryDetailUiState,
    topBarClearance: Dp,
    onRetry: () -> Unit,
) {
    val canUnlock = uiState.siteDescriptor?.let {
        it.hasCapability(SiteCapability.CHALLENGE_VERIFICATION) && it.networkProfile.useBrowserChallengeApi
    } == true
    Box(modifier = Modifier.fillMaxSize().padding(top = topBarClearance)) {
        RavenErrorState(
            title = if (uiState.challengeRequired) "需安全验证" else "图集加载失败",
            message = uiState.errorMessage ?: "无法获取图集详情，请检查网络或重试。",
            onRetry = onRetry,
            secondaryActionLabel = when {
                canUnlock -> "解锁完整图集"
                uiState.challengeRequired -> "打开安全验证"
                else -> null
            },
            onSecondaryActionClick = if (canUnlock) {
                { navigator.openGalleryUnlock(uiState.siteId, uiState.url) }
            } else if (uiState.challengeRequired) {
                { navigator.openSiteChallenge(uiState.siteId, uiState.url) }
            } else null,
        )
    }
}
