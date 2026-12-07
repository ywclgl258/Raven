package com.raven.app.feature.reader.novel

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenCircularProgress
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.model.NovelChapterRef
import com.raven.app.core.model.NovelVolume

@Composable
internal fun NovelCatalogToolbar(
    isReversed: Boolean,
    cachingLabel: String?,
    hasCache: Boolean,
    onToggleOrder: () -> Unit,
    onCacheAll: () -> Unit,
    onCancelCache: () -> Unit,
    onClearCache: () -> Unit,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        RavenTextButton(
            text = if (isReversed) "倒序" else "正序",
            onClick = onToggleOrder,
            leadingIcon = RavenIcons.Outlined.SwapVert,
            accent = false,
            size = RavenButtonSize.Small,
        )
        Spacer(Modifier.weight(1f))
        if (cachingLabel != null) {
            Text(cachingLabel, style = MaterialTheme.typography.labelMedium, color = colors.crimson)
            RavenTextButton(text = "停止", onClick = onCancelCache, size = RavenButtonSize.Small)
        } else {
            RavenTextButton(text = "缓存全书", onClick = onCacheAll, leadingIcon = RavenIcons.Outlined.Download, size = RavenButtonSize.Small)
            if (hasCache) {
                RavenTextButton(text = "清缓存", onClick = onClearCache, accent = false, size = RavenButtonSize.Small)
            }
        }
    }
}

@Composable
internal fun NovelVolumeHeader(
    volume: NovelVolume,
    expanded: Boolean,
    readCount: Int,
    cachedCount: Int,
    onToggleExpand: () -> Unit,
    onCacheVolume: (() -> Unit)? = null,
    isLoading: Boolean = false,
) {
    val colors = LocalRavenColors.current
    val total = volume.chapters.size
    val statusText = when {
        isLoading -> "正在加载分卷目录…"
        volume.lazyChapters && total == 0 -> "点击展开加载章节"
        else -> buildString {
            append(if (total > 0 && readCount >= total) "已读完" else "已读 $readCount/$total 章")
            if (cachedCount > 0) append(" · 已缓存 $cachedCount")
        }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RavenShapes.CardShape)
            .background(colors.surface2)
            .border(0.5.dp, colors.hairline, RavenShapes.CardShape)
            .clickable(onClick = onToggleExpand)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = if (expanded) RavenIcons.Outlined.ExpandLess else RavenIcons.Outlined.ExpandMore,
            contentDescription = null,
            tint = colors.inkSecondary,
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(volume.title.ifBlank { "正文卷" }, style = MaterialTheme.typography.titleSmall, color = colors.inkPrimary)
            Text(statusText, style = MaterialTheme.typography.labelSmall, color = colors.inkSecondary)
        }
        if (onCacheVolume != null) {
            RavenTextButton(text = "缓存本卷", onClick = onCacheVolume, accent = false, size = RavenButtonSize.Small)
        }
    }
}

@Composable
internal fun NovelChapterRow(
    chapter: NovelChapterRef,
    isActive: Boolean,
    isCached: Boolean,
    progressPercent: Int?,
    onClick: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val isFinished = (progressPercent ?: 0) >= 95
    val bg = if (isActive) colors.crimson.copy(alpha = 0.14f) else colors.surface1
    val titleColor = when {
        isActive -> colors.crimson
        isFinished -> colors.inkTertiary
        else -> colors.inkPrimary
    }
    val statusLabel = buildList {
        if (isActive) add("续读")
        else if (progressPercent != null && progressPercent > 0) add(if (isFinished) "已读完" else "$progressPercent%")
        if (isCached) add("已缓存")
    }.joinToString(" · ")

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RavenShapes.CardShape)
            .background(bg)
            .border(0.5.dp, if (isActive) colors.crimson else colors.hairline, RavenShapes.CardShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = chapter.title,
            style = MaterialTheme.typography.bodyMedium,
            color = titleColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (statusLabel.isNotEmpty()) {
            Text(
                text = statusLabel,
                style = MaterialTheme.typography.labelSmall,
                color = if (isActive) colors.crimson else colors.inkSecondary,
            )
        }
    }
}

@Composable
internal fun NovelVolumeStatusRow(isLoading: Boolean, errorMessage: String?, onRetry: () -> Unit) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier.fillMaxWidth().clip(RavenShapes.CardShape).background(colors.surface1)
            .border(0.5.dp, colors.hairline, RavenShapes.CardShape).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (isLoading) {
            RavenCircularProgress()
            Text("正在加载分卷目录…", style = MaterialTheme.typography.bodySmall, color = colors.inkSecondary)
        } else {
            Text(errorMessage ?: "分卷目录为空", style = MaterialTheme.typography.bodySmall, color = colors.inkSecondary, modifier = Modifier.weight(1f))
            RavenTextButton(text = "重试", onClick = onRetry, size = RavenButtonSize.Small)
        }
    }
}

internal fun LazyListScope.novelVolumeCatalogItems(
    orderedVolumes: List<Pair<Int, NovelVolume>>,
    expandedVolumes: Set<Int>,
    loadingVolumeIds: Set<String>,
    volumeErrors: Map<String, String>,
    cachedChapterIds: Set<String>,
    chapterProgress: Map<String, NovelChapterProgress>,
    activeChapterId: String?,
    isReversed: Boolean,
    keyPrefix: String = "vol",
    onToggleExpand: (Int) -> Unit,
    onRetryVolume: (Int) -> Unit,
    onCacheVolume: ((Int) -> Unit)? = null,
    onOpenChapter: (NovelChapterRef) -> Unit,
) {
    orderedVolumes.forEach { (volIndex, volume) ->
        val volKey = volume.id.ifBlank { volIndex.toString() }
        val isExpanded = volIndex in expandedVolumes
        val isVolLoading = volKey in loadingVolumeIds
        val volError = volumeErrors[volKey]
        val readCount = volume.chapters.count { (chapterProgress[it.id]?.percent ?: 0) >= 95 }
        val cachedCount = volume.chapters.count { it.id in cachedChapterIds }
        item(key = "${keyPrefix}_header_$volIndex") {
            NovelVolumeHeader(
                volume = volume,
                expanded = isExpanded,
                readCount = readCount,
                cachedCount = cachedCount,
                onToggleExpand = { onToggleExpand(volIndex) },
                onCacheVolume = onCacheVolume?.let { cb -> { cb(volIndex) } },
                isLoading = isVolLoading,
            )
        }
        if (isExpanded) {
            if (isVolLoading || volError != null) {
                item(key = "${keyPrefix}_status_$volIndex") {
                    NovelVolumeStatusRow(isLoading = isVolLoading, errorMessage = volError, onRetry = { onRetryVolume(volIndex) })
                }
            } else {
                val chapters = if (isReversed) volume.chapters.reversed() else volume.chapters
                items(chapters, key = { "${keyPrefix}_${volIndex}_${it.id}" }) { chapter ->
                    NovelChapterRow(
                        chapter = chapter,
                        isActive = activeChapterId == chapter.id,
                        isCached = chapter.id in cachedChapterIds,
                        progressPercent = chapterProgress[chapter.id]?.percent,
                        onClick = { onOpenChapter(chapter) },
                    )
                }
            }
        }
    }
}
