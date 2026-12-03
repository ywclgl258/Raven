package com.raven.app.feature.library

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.media.download.GalleryDownloadQuality
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/** 下载条目卡片层：海报卡与列表卡及其详情文案。 */
@Composable
internal fun RetryCountdownText(retryAtEpochMs: Long?) {
    val colors = LocalRavenColors.current
    val nowMs by produceState(initialValue = System.currentTimeMillis(), key1 = retryAtEpochMs) {
        val target = retryAtEpochMs ?: return@produceState
        while (value < target) {
            delay(1_000L)
            value = System.currentTimeMillis()
        }
    }
    Text(
        text = formatRetryCountdown(retryAtEpochMs, nowMs),
        style = MaterialTheme.typography.labelSmall.tabular(),
        color = colors.warning,
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun DownloadPosterCard(
    item: DownloadItem,
    siteLabel: String,
    onPrimaryClick: () -> Unit,
    onMenuClick: () -> Unit,
    modifier: Modifier = Modifier,
    selectionMode: Boolean = false,
    selected: Boolean = false,
    onLongClick: (() -> Unit)? = null,
) {
    val colors = LocalRavenColors.current
    val tone = when (item.status) {
        DownloadStatus.COMPLETED -> RavenStatusTone.SUCCESS
        DownloadStatus.DOWNLOADING -> RavenStatusTone.ACCENT
        DownloadStatus.QUEUED, DownloadStatus.PAUSED, DownloadStatus.RETRY_WAIT -> RavenStatusTone.WARNING
        DownloadStatus.FAILED, DownloadStatus.CANCELLED -> RavenStatusTone.ERROR
    }
    val detailLine = remember(item) { downloadDetailLine(item) }
    val borderColor = if (selected) colors.crimson else colors.hairline

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RavenShapes.CardShape)
            .background(if (selected) colors.crimson.copy(alpha = 0.08f) else colors.surface1)
            .border(if (selected) 1.dp else 0.5.dp, borderColor, RavenShapes.CardShape)
            .ravenSpringPress()
            .combinedClickable(
                role = Role.Button,
                onClickLabel = if (selectionMode) "切换选中" else item.primaryActionLabel(),
                onClick = onPrimaryClick,
                onLongClick = onLongClick,
            )
            .testTag("download_card_${item.id}"),
    ) {
        DownloadPosterCover(item, selectionMode, selected, tone)

        DownloadPosterDetails(
            item, siteLabel, onPrimaryClick, onMenuClick, selectionMode, detailLine,
        )
    }
}

internal fun downloadDetailLine(item: DownloadItem): String = buildList {
    if (item.kind != DownloadKind.VIDEO && item.totalUnits > 0) {
        val pagePct = ((item.completedUnits.toFloat() / item.totalUnits.toFloat()) * 100f)
            .roundToInt()
            .coerceIn(0, 100)
        if (item.status != DownloadStatus.COMPLETED) {
            add("${item.completedUnits} / ${item.totalUnits} 页 ($pagePct%)")
        } else {
            add("${item.completedUnits} / ${item.totalUnits} 页")
        }
    } else if (item.status != DownloadStatus.COMPLETED) {
        if (item.progressFraction > 0f) {
            add("${(item.progressFraction * 100f).roundToInt().coerceIn(0, 100)}%")
        } else if (item.status == DownloadStatus.DOWNLOADING) {
            add("正在连接…")
        }
    }
    val quality = if (item.kind == DownloadKind.VIDEO) item.quality else when (GalleryDownloadQuality.fromValue(item.quality)) {
        GalleryDownloadQuality.ORIGINAL -> "原站原图"
        GalleryDownloadQuality.STANDARD -> "标准图"
        null -> item.quality
    }
    quality?.takeIf { it.isNotBlank() }?.let(::add)
    val totalBytes = item.totalBytes?.takeIf { it > 0L }
    if (item.status != DownloadStatus.COMPLETED && item.downloadedBytes > 0L && totalBytes != null) {
        add("${RavenFormatters.formatByteSize(item.downloadedBytes)} / ${RavenFormatters.formatByteSize(totalBytes)}")
    } else if (item.status != DownloadStatus.COMPLETED && item.downloadedBytes > 0L) {
        add("已下载 ${RavenFormatters.formatByteSize(item.downloadedBytes)}")
    } else {
        val sizeBytes = totalBytes ?: item.downloadedBytes
        if (sizeBytes > 0L) add(RavenFormatters.formatByteSize(sizeBytes))
    }
}.joinToString(" · ")
