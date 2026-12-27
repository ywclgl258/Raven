package com.raven.app.feature.reader.novel

import androidx.compose.foundation.layout.Row
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.designsystem.component.AccountActionButton
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenCollapsibleTagSection
import com.raven.app.core.designsystem.component.RavenDetailActionBar
import com.raven.app.core.designsystem.component.RavenDetailActionItem
import com.raven.app.core.designsystem.component.RavenDetailAuthors
import com.raven.app.core.designsystem.component.RavenDetailTag
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenMetadataPill
import com.raven.app.core.designsystem.component.RavenMetadataRow
import com.raven.app.core.designsystem.component.RavenRemoveDownloadButton
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.component.RavenWorkCover
import com.raven.app.core.designsystem.component.RavenWorkOverview
import com.raven.app.core.designsystem.component.RavenWorkPrimaryAction
import com.raven.app.core.designsystem.component.ravenFavoriteAction
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.model.NovelDetail
import com.raven.app.core.model.TagRef
import com.raven.app.feature.reader.R

@Composable
internal fun NovelDetailOverview(
    detail: NovelDetail,
    state: NovelDetailUiState,
    actions: NovelDetailActions,
    onLocate: () -> Unit,
) {
    val item = detail.item
    RavenWorkOverview(
        title = item.title,
        description = detail.description,
        layout = actions.workLayout,
        hasCover = item.coverUrl.isNotBlank(),
        coverAspectRatio = item.coverAspectRatio,
        cover = {
            RavenWorkCover(
                url = item.coverUrl,
                siteId = item.siteId,
                title = item.title,
                onClick = actions.onCoverClick.takeIf { item.coverUrl.isNotBlank() },
            )
        },
        creators = {
            RavenDetailAuthors(
                authors = detail.authors,
                onClick = actions.onAuthorClick,
                fallback = item.author,
                onLongClick = actions.onAuthorLongClick,
                requireId = true,
            )
        },
        metadata = { NovelFacts(detail) },
        primaryAction = { NovelReadingAction(detail, state, actions, onLocate) },
        actions = { NovelDetailActionBar(detail, state, actions) },
        tags = { NovelTags(detail.tags, actions.onTagClick, actions.onTagLongClick) },
    )
}

@Composable
private fun NovelReadingAction(
    detail: NovelDetail,
    state: NovelDetailUiState,
    actions: NovelDetailActions,
    onLocate: () -> Unit,
) {
    val resume = state.history != null
    val index = if (resume) state.resumeVolumeIndex else 0
    val volume = detail.volumes.getOrNull(index)
    val key = volume?.id?.ifBlank { index.toString() }
    val chapter = if (resume) state.resumeChapter else volume?.chapters?.firstOrNull()
    val loading = chapter == null && key in state.loadingVolumeIds
    val failed = chapter == null && key in state.volumeErrors
    if (resume) NovelResumeLocation(state, onLocate)
    val fallback = if (detail.volumes.isEmpty()) "暂无章节" else "从目录选择"
    val label = when {
        failed -> "重新加载目录"
        chapter == null -> fallback
        else -> if (resume) "继续阅读" else "开始阅读"
    }
    RavenWorkPrimaryAction(
        text = if (loading) "正在加载目录" else label,
        icon = if (failed) RavenIcons.Outlined.Refresh else RavenIcons.Outlined.AutoStories,
        modifier = Modifier.testTag(if (chapter != null) "novel_read_action" else "novel_catalog_action"),
        enabled = chapter != null || detail.volumes.isNotEmpty(),
        loading = loading,
        onClick = {
            when {
                failed -> actions.onEnsureVolumeLoaded(index)
                chapter != null -> actions.onOpenChapter(chapter)
                else -> onLocate()
            }
        },
    )
}

@Composable
private fun NovelFacts(detail: NovelDetail) {
    val volumes = detail.volumes
    val showChapters = volumes.none { it.lazyChapters && it.chapters.isEmpty() }
    val pills = buildList {
        if (detail.statusLabel.isNotBlank()) add(RavenMetadataPill(detail.statusLabel, tabular = false))
        if (volumes.isNotEmpty()) {
            add(RavenMetadataPill(stringResource(R.string.novel_volume_count, volumes.size)))
            if (showChapters) add(RavenMetadataPill(stringResource(R.string.novel_chapter_count, volumes.sumOf { it.chapters.size })))
        }
    }
    RavenMetadataRow(pills, listOf(detail.imprint))
}

@Composable
private fun NovelTags(
    tags: List<TagRef>,
    onClick: ((TagRef) -> Unit)?,
    onLongClick: ((TagRef) -> Unit)? = null,
) {
    RavenCollapsibleTagSection(tags = tags, horizontalPadding = 0.dp) { tag ->
        val open = if (onClick != null && tag.slug.isNotBlank()) ({ onClick(tag) }) else null
        RavenDetailTag(
            tag = tag,
            onClick = open,
            onLongClick = onLongClick?.let { cb -> { cb(tag) } },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NovelDetailActionBar(detail: NovelDetail, state: NovelDetailUiState, actions: NovelDetailActions) {
    var showMore by rememberSaveable(detail.item.compositeKey) { mutableStateOf(false) }
    val web = !state.offlineOnly && !detail.item.siteId.isLocal && UrlSanitizer.isSafeHttpUrl(detail.item.url, allowHttp = true)
    val caching = state.cachingLabel != null
    val download = state.completedDownload
    var manageDownload by rememberSaveable(download?.id) { mutableStateOf(false) }
    val canClear = !caching && state.cachedChapterIds.isNotEmpty()
    val items = buildList {
        add(ravenFavoriteAction(state.isFavorite, actions.onToggleFavorite))
        if (!state.offlineOnly || download != null) {
            add(
                RavenDetailActionItem(
                    id = "cache",
                    label = when {
                        caching -> "停止"
                        download != null -> "已下载"
                        else -> "缓存全书"
                    },
                    icon = if (caching) RavenIcons.Outlined.StopCircle else RavenIcons.Outlined.Download,
                    active = caching || download != null,
                    onClick = {
                        when {
                            caching -> actions.onCancelCaching()
                            download != null -> manageDownload = true
                            else -> actions.onCacheAll()
                        }
                    },
                ),
            )
        }
        if (web || canClear) {
            add(RavenDetailActionItem("more", stringResource(R.string.novel_more), RavenIcons.Outlined.MoreVert, onClick = { showMore = true }))
        }
    }
    RavenDetailActionBar(actions = items)
    AccountActionButton(detail.item)
    state.cachingLabel?.let { Text(it, style = MaterialTheme.typography.labelMedium.tabular(), color = LocalRavenColors.current.crimsonText) }
    if (manageDownload && download != null) {
        RavenBottomSheet(title = "管理离线下载", onDismissRequest = { manageDownload = false }) {
            RavenRemoveDownloadButton(download, onDelete = {
                manageDownload = false
                actions.onDeleteDownload(it)
            })
            if (!state.offlineOnly) {
                RavenGroupedRow(
                    title = "缓存全书",
                    icon = RavenIcons.Outlined.Download,
                    onClick = { manageDownload = false; actions.onCacheAll() },
                )
            }
        }
    }
    if (!showMore || (!web && !canClear)) return
    RavenBottomSheet(title = stringResource(R.string.novel_more_actions), onDismissRequest = { showMore = false }) {
        RavenGroupedSection {
            if (web) {
                RavenGroupedRow(
                    title = stringResource(R.string.novel_open_web),
                    icon = RavenIcons.Outlined.OpenInBrowser,
                    onClick = { showMore = false; actions.onOpenBrowser() },
                )
            }
            if (web && canClear) RavenGroupedDivider(insetWithIcon = true)
            if (canClear) {
                RavenGroupedRow(
                    title = "清缓存",
                    icon = RavenIcons.Outlined.DeleteOutline,
                    onClick = { showMore = false; actions.onClearCache() },
                )
            }
        }
    }
}

@Composable
private fun NovelResumeLocation(state: NovelDetailUiState, onLocate: () -> Unit) {
    val volume = state.detail?.volumes?.getOrNull(state.resumeVolumeIndex) ?: return
    val key = volume.id.ifBlank { state.resumeVolumeIndex.toString() }
    val chapter = state.resumeChapter
    val text = if (chapter != null) {
        val percent = state.chapterProgress[chapter.id]?.let { "${it.percent}%" }
        val location = listOfNotNull(volume.title.takeIf(String::isNotBlank), chapter.title, percent).joinToString(" · ")
        "上次读到 $location"
    } else {
        state.volumeErrors[key] ?: if (key in state.loadingVolumeIds) "正在查找上次章节…" else "未找到上次章节，请从目录选择"
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall,
            color = LocalRavenColors.current.inkSecondary,
        )
        RavenTextButton(text = "定位", onClick = onLocate, size = RavenButtonSize.Small)
    }
}
