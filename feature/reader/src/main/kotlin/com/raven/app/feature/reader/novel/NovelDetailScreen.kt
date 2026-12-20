package com.raven.app.feature.reader.novel

import android.content.Intent
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenCompactBanner
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.component.RavenWorkErrorState
import com.raven.app.core.designsystem.component.RavenInlineBanner
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.component.RavenWorkDetailLayout
import com.raven.app.core.designsystem.component.RavenWorkDetailList
import com.raven.app.core.designsystem.component.RavenWorkDetailScaffold
import com.raven.app.core.designsystem.component.RavenWorkLoading
import com.raven.app.core.designsystem.theme.RavenSpacing
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.NovelChapterRef
import com.raven.app.core.model.NovelDetail
import com.raven.app.core.model.NovelVolume
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.WorkLayout
import com.raven.app.feature.reader.R
import com.raven.app.feature.reader.WorkCommentsAction
import com.raven.app.feature.reader.launchExternalIntent

@Composable
private fun NovelDetailNotice(ui: NovelDetailUiState, onRetry: () -> Unit, onDismiss: () -> Unit) {
    val padding = Modifier.padding(horizontal = RavenSpacing.ScreenHorizontal, vertical = RavenSpacing.Tight)
    if (ui.actionMessage != null) {
        RavenInlineBanner(
            message = ui.actionMessage,
            modifier = padding,
            action = { RavenTextButton(text = stringResource(R.string.novel_dismiss_notice), onClick = onDismiss, size = RavenButtonSize.Small) },
        )
    } else if (ui.detail != null && ui.errorMessage != null) {
        RavenCompactBanner(
            message = stringResource(R.string.novel_refresh_failed),
            tone = RavenStatusTone.WARNING,
            modifier = padding,
            trailing = {
                RavenTextButton(
                    text = stringResource(com.raven.app.core.designsystem.R.string.raven_retry),
                    onClick = onRetry,
                    size = RavenButtonSize.Small,
                )
            },
        )
    }
}

@Composable
fun NovelDetailScreen(
    viewModel: NovelDetailViewModel,
    onOpenChapter: (NovelDetail, NovelChapterRef) -> Unit,
    onBack: () -> Unit,
    onAuthorClick: ((AuthorRef) -> Unit)? = null,
    onTagClick: ((TagRef) -> Unit)? = null,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val work by viewModel.work.collectAsStateWithLifecycle()
    val detail = uiState.detail
    val context = LocalContext.current
    val noBrowser = stringResource(R.string.novel_no_browser)
    var showCoverLightbox by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refreshLocalState() }

    RavenWorkDetailScaffold(
        item = detail?.item ?: viewModel.placeholderItem,
        onBack = onBack,
        actions = { if (detail != null) WorkCommentsAction(work) },
        notice = {
            NovelDetailNotice(
                uiState, onRetry = { viewModel.load(forceRefresh = true) }, onDismiss = viewModel::clearMessage,
            )
        },
    ) { layout ->
        when {
            uiState.isLoading && detail == null -> RavenWorkLoading(layout, placeholderItem = viewModel.placeholderItem)
            uiState.errorMessage != null && detail == null -> RavenWorkErrorState(
                item = viewModel.placeholderItem,
                title = "无法打开轻小说",
                message = uiState.errorMessage ?: "请稍后重试",
                onRetry = { viewModel.load(forceRefresh = true) },
            )
            detail != null -> NovelDetailBody(
                detail, uiState, layout,
                NovelDetailActions(
                    workLayout = work.layout,
                    onOpenChapter = { onOpenChapter(detail, it) },
                    onCoverClick = { showCoverLightbox = true },
                    onOpenBrowser = {
                        val intent = Intent(Intent.ACTION_VIEW, detail.item.url.toUri())
                        launchExternalIntent(context, intent) { viewModel.showNotice(noBrowser) }
                    },
                    onAuthorClick = onAuthorClick?.takeIf { uiState.supportsTagAndAuthorBrowse },
                    onTagClick = onTagClick?.takeIf { uiState.supportsTagAndAuthorBrowse },
                    onToggleFavorite = viewModel::toggleFavorite,
                    onToggleOrder = viewModel::toggleOrder,
                    onCacheAll = viewModel::cacheAll,
                    onCancelCaching = viewModel::cancelCaching,
                    onClearCache = viewModel::clearCache,
                    onEnsureVolumeLoaded = viewModel::ensureVolumeLoaded,
                    onCacheVolume = viewModel::cacheVolume,
                ),
            )
        }
    }
    if (showCoverLightbox && detail != null) {
        NovelImageLightbox(
            urls = listOf(detail.item.coverUrl),
            initialIndex = 0,
            siteId = detail.item.siteId,
            onDismiss = { showCoverLightbox = false },
        )
    }
}

internal data class NovelDetailActions(
    val onOpenChapter: (NovelChapterRef) -> Unit,
    val onCoverClick: () -> Unit,
    val onOpenBrowser: () -> Unit,
    val onAuthorClick: ((AuthorRef) -> Unit)?,
    val onTagClick: ((TagRef) -> Unit)?,
    val onToggleFavorite: () -> Unit,
    val onToggleOrder: () -> Unit,
    val onCacheAll: () -> Unit,
    val onCancelCaching: () -> Unit,
    val onClearCache: () -> Unit,
    val onEnsureVolumeLoaded: (Int) -> Unit,
    val onCacheVolume: (Int) -> Unit,
    val workLayout: WorkLayout = WorkLayout.Default,
)

@Composable
internal fun NovelDetailBody(
    detail: NovelDetail,
    uiState: NovelDetailUiState,
    layout: RavenWorkDetailLayout,
    actions: NovelDetailActions,
) {
    val orderedVolumes = remember(detail.volumes, uiState.isOrderReversed) {
        val indexed = detail.volumes.mapIndexed { idx, vol -> idx to vol }
        if (uiState.isOrderReversed) indexed.reversed() else indexed
    }
    val activeVolume = uiState.resumeVolumeIndex
    var expandedVolumes by remember(detail.item.id, activeVolume) { mutableStateOf(setOf(activeVolume)) }
    RavenWorkDetailList(
        layout = layout,
        overview = {
            NovelDetailOverview(detail, uiState, actions) {
                expandedVolumes = setOf(activeVolume)
                layout.listState.requestScrollToItem(uiState.resumeCatalogIndex(layout.twoPane))
            }
        },
    ) {
        item(key = "catalog_toolbar", contentType = "catalog_toolbar") {
            NovelCatalogToolbar(uiState.isOrderReversed, actions.onToggleOrder)
        }
        novelVolumeCatalogItems(
            catalog = uiState.catalogData(orderedVolumes, expandedVolumes),
            actions = NovelCatalogActions(
                onToggleExpand = { volIdx ->
                    val expanding = volIdx !in expandedVolumes
                    expandedVolumes = if (expanding) expandedVolumes + volIdx else expandedVolumes - volIdx
                    if (expanding) actions.onEnsureVolumeLoaded(volIdx)
                },
                onRetryVolume = actions.onEnsureVolumeLoaded,
                onCacheVolume = actions.onCacheVolume,
                onOpenChapter = actions.onOpenChapter,
            ),
            keyPrefix = "detail",
        )
    }
}

/** 默认展开续读章节所在分卷，没有续读记录时展开首卷。 */
private fun NovelDetailUiState.catalogData(
    orderedVolumes: List<Pair<Int, NovelVolume>>,
    expanded: Set<Int>,
) = NovelCatalogData(
    orderedVolumes = orderedVolumes,
    expandedVolumes = expanded,
    loadingVolumeIds = loadingVolumeIds,
    volumeErrors = volumeErrors,
    cachedChapterIds = cachedChapterIds,
    chapterProgress = chapterProgress,
    activeChapterId = resumeChapter?.id,
    isReversed = isOrderReversed,
)

// 定位时只展开目标卷，双栏的作品信息在目录列表之外。
internal fun NovelDetailUiState.resumeCatalogIndex(twoPane: Boolean = false): Int {
    val volumes = detail?.volumes ?: return 0
    val chapters = volumes.getOrNull(resumeVolumeIndex)?.chapters ?: return 0
    val headerCount = if (twoPane) 1 else 2
    val volumeRow = headerCount + if (isOrderReversed) volumes.lastIndex - resumeVolumeIndex else resumeVolumeIndex
    val chapter = chapters.indexOfFirst { it.id == resumeChapter?.id }
    if (chapter < 0) return volumeRow
    return volumeRow + 1 + if (isOrderReversed) chapters.lastIndex - chapter else chapter
}
