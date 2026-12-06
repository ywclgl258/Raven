package com.raven.app.feature.reader.novel

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
) {
    val colors = LocalRavenColors.current
    val total = volume.chapters.size
    val statusText = buildString {
        append(if (total > 0 && readCount >= total) "已读完" else "已读 $readCount/$total 章")
        if (cachedCount > 0) append(" · 已缓存 $cachedCount")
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
internal fun NovelCenteredLoading(message: String) {
    val colors = LocalRavenColors.current
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            RavenCircularProgress()
            Text(text = message, style = MaterialTheme.typography.bodyMedium, color = colors.inkSecondary)
        }
    }
}
