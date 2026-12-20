package com.raven.app.feature.reader

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenContentCrossfade
import com.raven.app.core.designsystem.component.RavenWorkErrorState
import com.raven.app.core.designsystem.component.RavenWorkDetailLayout
import com.raven.app.core.designsystem.component.RavenWorkLoading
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
    layout: RavenWorkDetailLayout,
    stageKey: Int,
    showAllPreviewPagesState: MutableState<Boolean>,
    actions: GalleryDetailActions,
    picking: Boolean,
    onPickingChange: (Boolean) -> Unit,
) {
    RavenContentCrossfade(targetState = stageKey) { stage ->
        when (stage) {
            0 -> RavenWorkLoading(layout, placeholderItem = uiState.placeholderItem)
            1 -> Box(Modifier.fillMaxSize()) {
                GalleryAuthGateCard(
                    siteName = uiState.siteDisplayName,
                    message = uiState.authMessage
                        ?: "该站点需要有效登录会话后才能浏览图集，请前往账号管理完成登录或导入 Cookie。",
                    onOpenAccount = { navigator.openSiteAccount(uiState.siteId) },
                    onRetry = actions.loadActions.loadDetail,
                    modifier = Modifier.align(Alignment.TopCenter),
                )
            }
            2 -> GalleryDetailErrorState(navigator, uiState, actions.loadActions.loadDetail)
            else -> {
                val activeDetail = detail ?: return@RavenContentCrossfade
                val navigation = GalleryDetailNavigation(
                    navigator, uiState, activeDetail, resolveReaderParent(activeDetail, parent),
                    onAskChapterPick = { onPickingChange(true) },
                )
                GalleryDetailContent(
                    uiState = uiState,
                    detail = activeDetail,
                    layout = layout,
                    showAllPreviewPages = showAllPreviewPagesState.value,
                    onExpandAllPages = { showAllPreviewPagesState.value = true },
                    navigation = navigation,
                    actions = actions,
                )
                if (picking) {
                    GalleryPositionSheet(uiState, activeDetail, actions.loadActions.refreshChapters, navigation) {
                        onPickingChange(false)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GalleryPositionSheet(
    state: GalleryDetailUiState,
    detail: GalleryDetail,
    refresh: () -> Unit,
    navigation: GalleryDetailNavigation,
    dismiss: () -> Unit,
) {
    val serial = !detail.chaptersUrl.isNullOrBlank()
    val title = stringResource(if (serial) R.string.gallery_open_chapters else R.string.gallery_jump_page)
    RavenBottomSheet(onDismissRequest = dismiss, title = title) {
        if (serial) {
            GalleryDetailChapterPicker(state, detail, refresh) { chapter ->
                dismiss()
                navigation.openChapter(chapter)
            }
        } else {
            PageJumpEditor(
                pages = if (state.offlineOnly) state.downloadedPages else emptyList(),
                totalPages = maxOf(detail.pageCount, detail.pages.size),
                onDismiss = dismiss,
                onJumpToPage = { navigation.openReader(it, state.isLocal) },
            )
        }
    }
}

/** Error state for a failed or challenge-gated gallery, offering full-gallery unlock or browser fallback. */
@Composable
private fun GalleryDetailErrorState(
    navigator: ReaderNavigator,
    uiState: GalleryDetailUiState,
    onRetry: () -> Unit,
) {
    val canUnlock = uiState.siteDescriptor?.let {
        it.hasCapability(SiteCapability.CHALLENGE_VERIFICATION) && it.networkProfile.useBrowserChallengeApi
    } == true
    RavenWorkErrorState(
        item = uiState.placeholderItem,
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
