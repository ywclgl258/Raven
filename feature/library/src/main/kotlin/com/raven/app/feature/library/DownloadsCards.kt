package com.raven.app.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenDownloadRowState
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.component.resolveDownloadRowTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.RavenTabularSmallTextStyle
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.media.download.GalleryDownloadQuality
import com.raven.app.core.model.DownloadErrorCategory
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
        style = RavenTabularSmallTextStyle,
        color = colors.warning,
    )
}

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
    tagLine: String = "",
) {
    val detailLine = remember(item) { downloadDetailLine(item) }
    Column(
        modifier = modifier.downloadCardSurface(item, selectionMode, selected, onPrimaryClick, onLongClick),
    ) {
        DownloadPosterCover(item, selectionMode, selected, onPrimaryClick, onMenuClick)

        DownloadPosterDetails(item, siteLabel, detailLine, tagLine)
    }
}

/** Compact one-line label preview for waterfall cards (first three effective tags). */
internal fun downloadTagLine(tags: List<DownloadTagOption>?): String =
    tags.orEmpty().take(3).joinToString(" · ") { it.label }

private val DefaultDownloadRowStates: Map<DownloadStatus, RavenDownloadRowState> = mapOf(
    DownloadStatus.QUEUED to RavenDownloadRowState.QUEUED,
    DownloadStatus.DOWNLOADING to RavenDownloadRowState.DOWNLOADING,
    DownloadStatus.PAUSED to RavenDownloadRowState.PAUSED_USER,
    DownloadStatus.RETRY_WAIT to RavenDownloadRowState.PAUSED_METERED,
    DownloadStatus.COMPLETED to RavenDownloadRowState.COMPLETED,
    DownloadStatus.FAILED to RavenDownloadRowState.FAILED,
    DownloadStatus.CANCELLED to RavenDownloadRowState.CANCELLED,
)

private val MeteredPauseKeywords: List<String> = listOf("wi-fi", "wifi", "计费", "流量", "移动网络", "metered")

internal fun resolveDownloadItemRowState(
    status: DownloadStatus,
    errorCategory: DownloadErrorCategory? = null,
    errorMessage: String? = null,
): RavenDownloadRowState {
    if (errorCategory == DownloadErrorCategory.RATE_LIMITED &&
        (status == DownloadStatus.PAUSED || status == DownloadStatus.RETRY_WAIT || status == DownloadStatus.FAILED)
    ) {
        return RavenDownloadRowState.RATE_LIMITED
    }
    if (status == DownloadStatus.PAUSED &&
        errorMessage != null &&
        MeteredPauseKeywords.any { errorMessage.contains(it, ignoreCase = true) }
    ) {
        return RavenDownloadRowState.PAUSED_METERED
    }
    if (status == DownloadStatus.FAILED && errorCategory == DownloadErrorCategory.STORAGE) {
        return RavenDownloadRowState.NO_SPACE
    }
    return DefaultDownloadRowStates.getValue(status)
}

internal fun DownloadStatus.downloadStatusTone(
    errorCategory: DownloadErrorCategory? = null,
    errorMessage: String? = null,
): RavenStatusTone = resolveDownloadRowTone(
    resolveDownloadItemRowState(this, errorCategory, errorMessage),
)

/** Download status pill; completed items read as a neutral check badge instead of a green success pill. */
@Composable
internal fun DownloadStatusPill(
    status: DownloadStatus,
    modifier: Modifier = Modifier,
    errorCategory: DownloadErrorCategory? = null,
    errorMessage: String? = null,
) {
    RavenStatusPill(
        text = status.displayLabel(),
        tone = if (status == DownloadStatus.COMPLETED) {
            RavenStatusTone.NEUTRAL
        } else {
            status.downloadStatusTone(errorCategory, errorMessage)
        },
        icon = if (status == DownloadStatus.COMPLETED) RavenIcons.Outlined.Check else null,
        modifier = modifier,
    )
}

@Composable
internal fun Modifier.downloadCardSurface(
    item: DownloadItem,
    selectionMode: Boolean,
    selected: Boolean,
    onPrimaryClick: () -> Unit,
    onSelect: (() -> Unit)?,
): Modifier {
    val colors = LocalRavenColors.current
    val selectLabel = stringResource(R.string.library_download_select)
    return fillMaxWidth()
        .clip(RavenShapes.CardShape)
        .background(if (selected) colors.crimson.copy(alpha = 0.08f) else colors.surface1)
        .border(if (selected) 1.dp else 0.5.dp, if (selected) colors.crimson else colors.hairline, RavenShapes.CardShape)
        .ravenSpringPress()
        .clickable(
            role = Role.Button,
            onClickLabel = if (selectionMode) stringResource(R.string.library_download_toggle_selection) else item.primaryActionLabel(),
            onClick = onPrimaryClick,
        )
        .semantics {
            if (onSelect != null) {
                onLongClick(label = selectLabel) {
                    onSelect()
                    true
                }
            }
        }
        .testTag("download_card_${item.id}")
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
