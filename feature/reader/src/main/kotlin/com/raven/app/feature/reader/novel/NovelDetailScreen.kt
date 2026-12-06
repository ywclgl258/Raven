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
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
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
import com.raven.app.core.model.NovelChapterRef
import com.raven.app.core.model.NovelDetail
import com.raven.app.core.model.NovelVolume

@Composable
fun NovelDetailScreen(
    viewModel: NovelDetailViewModel,
    onOpenChapter: (NovelDetail, NovelChapterRef) -> Unit,
    onBack: () -> Unit,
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
                    onOpenBrowser = { runCatching { uriHandler.openUri(detail.item.url) } },
                    viewModel = viewModel,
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
    viewModel: NovelDetailViewModel,
) {
    val orderedVolumes = remember(detail.volumes, uiState.isOrderReversed) {
        val indexed = detail.volumes.mapIndexed { idx, vol -> idx to vol }
        if (uiState.isOrderReversed) indexed.reversed() else indexed
    }
    val initialExpanded = remember(detail.item.id, uiState.resumeChapter?.id) {
        val resumeId = uiState.resumeChapter?.id
        val foundIdx = detail.volumes.indexOfFirst { vol -> vol.chapters.any { it.id == resumeId } }
        setOf(if (foundIdx >= 0) foundIdx else 0)
    }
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
                onToggleFavorite = viewModel::toggleFavorite,
                onCoverClick = onCoverClick,
                onOpenBrowser = onOpenBrowser,
            )
        }
        item(key = "catalog_toolbar") {
            NovelCatalogToolbar(
                isReversed = uiState.isOrderReversed,
                cachingLabel = uiState.cachingLabel,
                hasCache = uiState.cachedChapterIds.isNotEmpty(),
                onToggleOrder = viewModel::toggleOrder,
                onCacheAll = { viewModel.cacheChapters(detail.allChapters) },
                onCancelCache = viewModel::cancelCaching,
                onClearCache = viewModel::clearCache,
            )
        }
        novelVolumeItems(
            orderedVolumes = orderedVolumes,
            expandedVolumes = expandedVolumes,
            uiState = uiState,
            onToggleExpand = { volIdx ->
                expandedVolumes = if (volIdx in expandedVolumes) expandedVolumes - volIdx else expandedVolumes + volIdx
            },
            onCacheVolume = viewModel::cacheChapters,
            onOpenChapter = onOpenChapter,
        )
    }
}

private fun LazyListScope.novelVolumeItems(
    orderedVolumes: List<Pair<Int, NovelVolume>>,
    expandedVolumes: Set<Int>,
    uiState: NovelDetailUiState,
    onToggleExpand: (Int) -> Unit,
    onCacheVolume: (List<NovelChapterRef>) -> Unit,
    onOpenChapter: (NovelChapterRef) -> Unit,
) {
    orderedVolumes.forEach { (volIndex, volume) ->
        val isExpanded = volIndex in expandedVolumes
        val readCount = volume.chapters.count { (uiState.chapterProgress[it.id]?.percent ?: 0) >= 95 }
        val cachedCount = volume.chapters.count { it.id in uiState.cachedChapterIds }
        item(key = "vol_header_$volIndex") {
            NovelVolumeHeader(
                volume = volume,
                expanded = isExpanded,
                readCount = readCount,
                cachedCount = cachedCount,
                onToggleExpand = { onToggleExpand(volIndex) },
                onCacheVolume = { onCacheVolume(volume.chapters) },
            )
        }
        if (isExpanded) {
            val chapters = if (uiState.isOrderReversed) volume.chapters.reversed() else volume.chapters
            items(chapters, key = { "${volIndex}_${it.id}" }) { chapter ->
                NovelChapterRow(
                    chapter = chapter,
                    isActive = uiState.resumeChapter?.id == chapter.id,
                    isCached = chapter.id in uiState.cachedChapterIds,
                    progressPercent = uiState.chapterProgress[chapter.id]?.percent,
                    onClick = { onOpenChapter(chapter) },
                )
            }
        }
    }
}
