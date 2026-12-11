package com.raven.app.feature.reader.novel

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenErrorState
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenInlineBanner
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.NovelChapterRef
import com.raven.app.core.model.NovelDetail
import com.raven.app.core.model.TagRef

@Composable
fun NovelDetailScreen(
    viewModel: NovelDetailViewModel,
    onOpenChapter: (NovelDetail, NovelChapterRef) -> Unit,
    onBack: () -> Unit,
    onAuthorClick: ((AuthorRef) -> Unit)? = null,
    onTagClick: ((TagRef) -> Unit)? = null,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = LocalRavenColors.current
    val uriHandler = LocalUriHandler.current
    var showCoverLightbox by remember { mutableStateOf(false) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refreshLocalState() }

    Column(modifier = Modifier.fillMaxSize().background(colors.canvas).statusBarsPadding()) {
        val detail = uiState.detail
        NovelDetailTopBar(title = detail?.item?.title ?: "轻小说详情", onBack = onBack)
        uiState.actionMessage?.let { msg ->
            RavenInlineBanner(
                message = msg,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                action = { RavenTextButton(text = "关闭", onClick = viewModel::clearMessage, size = RavenButtonSize.Small) },
            )
        }
        Box(modifier = Modifier.fillMaxSize()) {
            when {
                uiState.isLoading && detail == null -> NovelCenteredLoading(message = "正在加载目录与简介…")
                uiState.errorMessage != null && detail == null -> RavenErrorState(
                    message = uiState.errorMessage ?: "加载失败",
                    onRetry = viewModel::load,
                )
                detail != null -> NovelDetailBody(
                    detail = detail,
                    uiState = uiState,
                    onOpenChapter = { chapter -> onOpenChapter(detail, chapter) },
                    onCoverClick = { showCoverLightbox = true },
                    onOpenBrowser = {
                        if (!detail.item.siteId.isLocal) runCatching { uriHandler.openUri(detail.item.url) }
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
                )
            }
        }
    }

    val lightboxDetail = uiState.detail
    if (showCoverLightbox && lightboxDetail != null) {
        NovelImageLightbox(
            urls = listOf(lightboxDetail.item.coverUrl),
            initialIndex = 0,
            siteId = lightboxDetail.item.siteId,
            onDismiss = { showCoverLightbox = false },
        )
    }
}

@Composable
private fun NovelDetailTopBar(title: String, onBack: () -> Unit) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        RavenIconButton(onClick = onBack, icon = RavenIcons.AutoMirrored.ArrowBack, contentDescription = "返回")
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = colors.inkPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun NovelDetailBody(
    detail: NovelDetail,
    uiState: NovelDetailUiState,
    onOpenChapter: (NovelChapterRef) -> Unit,
    onCoverClick: () -> Unit,
    onOpenBrowser: () -> Unit,
    onAuthorClick: ((AuthorRef) -> Unit)?,
    onTagClick: ((TagRef) -> Unit)?,
    onToggleFavorite: () -> Unit,
    onToggleOrder: () -> Unit,
    onCacheAll: () -> Unit,
    onCancelCaching: () -> Unit,
    onClearCache: () -> Unit,
    onEnsureVolumeLoaded: (Int) -> Unit,
    onCacheVolume: (Int) -> Unit,
) {
    val orderedVolumes = remember(detail.volumes, uiState.isOrderReversed) {
        val indexed = detail.volumes.mapIndexed { idx, vol -> idx to vol }
        if (uiState.isOrderReversed) indexed.reversed() else indexed
    }
    val initialExpanded = remember(detail.item.id) { initialExpandedVolumeIndex(detail, uiState) }
    var expandedVolumes by remember(detail.item.id) { mutableStateOf(initialExpanded) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "header") {
            NovelDetailHeaderCard(
                detail = detail,
                isFavorite = uiState.isFavorite,
                resumeChapter = uiState.resumeChapter,
                onReadClick = onOpenChapter,
                onToggleFavorite = onToggleFavorite,
                onCoverClick = onCoverClick,
                onOpenBrowser = onOpenBrowser,
                onAuthorClick = onAuthorClick,
                onTagClick = onTagClick,
            )
        }
        item(key = "catalog_toolbar") {
            NovelCatalogToolbar(
                isReversed = uiState.isOrderReversed,
                cachingLabel = uiState.cachingLabel,
                hasCache = uiState.cachedChapterIds.isNotEmpty(),
                onToggleOrder = onToggleOrder,
                onCacheAll = onCacheAll,
                onCancelCache = onCancelCaching,
                onClearCache = onClearCache,
            )
        }
        novelVolumeCatalogItems(
            catalog = NovelCatalogData(
                orderedVolumes = orderedVolumes,
                expandedVolumes = expandedVolumes,
                loadingVolumeIds = uiState.loadingVolumeIds,
                volumeErrors = uiState.volumeErrors,
                cachedChapterIds = uiState.cachedChapterIds,
                chapterProgress = uiState.chapterProgress,
                activeChapterId = uiState.resumeChapter?.id,
                isReversed = uiState.isOrderReversed,
            ),
            actions = NovelCatalogActions(
                onToggleExpand = { volIdx ->
                    val expanding = volIdx !in expandedVolumes
                    expandedVolumes = if (expanding) expandedVolumes + volIdx else expandedVolumes - volIdx
                    if (expanding) onEnsureVolumeLoaded(volIdx)
                },
                onRetryVolume = onEnsureVolumeLoaded,
                onCacheVolume = onCacheVolume,
                onOpenChapter = onOpenChapter,
            ),
            keyPrefix = "detail",
        )
    }
}

/** 默认展开续读章节所在分卷，没有续读记录时展开首卷。 */
private fun initialExpandedVolumeIndex(detail: NovelDetail, uiState: NovelDetailUiState): Set<Int> {
    val resumeId = uiState.resumeChapter?.id
    val foundIdx = detail.volumes.indexOfFirst { vol -> vol.chapters.any { it.id == resumeId } }
    return setOf(if (foundIdx >= 0) foundIdx else 0)
}
