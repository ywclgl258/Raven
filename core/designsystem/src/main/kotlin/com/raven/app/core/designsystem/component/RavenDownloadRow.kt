package com.raven.app.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.model.SiteId

/**
 * Thirteen canonical download lifecycle states in Raven Design System v3.1.
 */
enum class RavenDownloadRowState {
    QUEUED,
    DOWNLOADING,
    PAUSED_USER,
    PAUSED_METERED,
    FAILED,
    VERIFYING,
    EXTRACTING,
    COMPLETED,
    CANCELLED,
    NO_SPACE,
    PERMISSION_DENIED,
    RATE_LIMITED,
    FILE_MISSING,
}

/**
 * Immutable presentation model for [RavenDownloadRow].
 */
@Immutable
data class RavenDownloadRowUiModel(
    val title: String,
    val state: RavenDownloadRowState,
    val statusText: String,
    val progress: Float? = null,
    val byteSummary: String = "",
    val thumbnailUrl: String? = null,
    val siteId: String = "",
    val primaryActionLabel: String? = null,
    val secondaryActionLabel: String? = null,
)

private const val DOWNLOAD_BYTES_THROTTLE_MS = 500L
private val DownloadCompactWidthThreshold = 320.dp

private val DownloadStateTones: Map<RavenDownloadRowState, RavenStatusTone> = mapOf(
    RavenDownloadRowState.QUEUED to RavenStatusTone.NEUTRAL,
    RavenDownloadRowState.DOWNLOADING to RavenStatusTone.ACCENT,
    RavenDownloadRowState.PAUSED_USER to RavenStatusTone.NEUTRAL,
    RavenDownloadRowState.PAUSED_METERED to RavenStatusTone.WARNING,
    RavenDownloadRowState.FAILED to RavenStatusTone.ERROR,
    RavenDownloadRowState.VERIFYING to RavenStatusTone.ACCENT,
    RavenDownloadRowState.EXTRACTING to RavenStatusTone.ACCENT,
    RavenDownloadRowState.COMPLETED to RavenStatusTone.SUCCESS,
    RavenDownloadRowState.CANCELLED to RavenStatusTone.NEUTRAL,
    RavenDownloadRowState.NO_SPACE to RavenStatusTone.ERROR,
    RavenDownloadRowState.PERMISSION_DENIED to RavenStatusTone.ERROR,
    RavenDownloadRowState.RATE_LIMITED to RavenStatusTone.WARNING,
    RavenDownloadRowState.FILE_MISSING to RavenStatusTone.NEUTRAL,
)

private val ActiveDownloadStates: Set<RavenDownloadRowState> = setOf(
    RavenDownloadRowState.DOWNLOADING,
    RavenDownloadRowState.VERIFYING,
    RavenDownloadRowState.EXTRACTING,
)

/** Maps each [RavenDownloadRowState] to its semantic [RavenStatusTone]. */
fun resolveDownloadRowTone(state: RavenDownloadRowState): RavenStatusTone =
    DownloadStateTones.getValue(state)

/** Enforces the 2Hz (`>= 500ms`) throttle cap for download byte-progress announcements and updates. */
fun shouldEmitDownloadBytesUpdate(lastUpdateMs: Long, nowMs: Long): Boolean =
    (nowMs - lastUpdateMs) >= DOWNLOAD_BYTES_THROTTLE_MS

/**
 * Stateless v3.1 download row featuring a `4dp` progress bar, `tnum` byte summary,
 * colorblind-safe [RavenStatusPill], and automatic trailing-action collapse at `<= 320dp`.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RavenDownloadRow(
    model: RavenDownloadRowUiModel,
    onPrimaryAction: (() -> Unit)? = null,
    onSecondaryAction: (() -> Unit)? = null,
    onOverflowClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val tone = resolveDownloadRowTone(model.state)
    val pulsing = model.state in ActiveDownloadStates

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .clip(RavenShapes.CardShape)
            .background(colors.surface1)
            .border(0.5.dp, colors.hairline, RavenShapes.CardShape)
            .padding(12.dp),
    ) {
        val compactActions = maxWidth <= DownloadCompactWidthThreshold
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!model.thumbnailUrl.isNullOrBlank()) {
                    DownloadRowThumbnail(url = model.thumbnailUrl, siteId = model.siteId)
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = model.title,
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.inkPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        val downloadIcon = if (model.state == RavenDownloadRowState.DOWNLOADING) {
                            RavenIcons.Outlined.Downloading
                        } else {
                            null
                        }
                        RavenStatusPill(text = model.statusText, tone = tone, icon = downloadIcon, pulsing = pulsing)
                        if (model.byteSummary.isNotBlank()) {
                            Text(
                                text = model.byteSummary,
                                style = MaterialTheme.typography.bodySmall.tabular(),
                                color = colors.inkSecondary,
                                maxLines = 2,
                            )
                        }
                    }
                }
                DownloadRowTrailingActions(
                    model = model,
                    compact = compactActions,
                    onPrimaryAction = onPrimaryAction,
                    onSecondaryAction = onSecondaryAction,
                    onOverflowClick = onOverflowClick,
                )
            }
            if (model.progress != null) {
                RavenLinearProgress(
                    progress = { model.progress },
                    height = 4.dp,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun DownloadRowThumbnail(url: String, siteId: String) {
    val colors = LocalRavenColors.current
    val resolvedSiteId = siteId.takeIf { it.isNotBlank() }?.let(SiteId::of)
    Box(
        modifier = Modifier
            .width(72.dp)
            .height(48.dp)
            .clip(RavenShapes.SmallShape)
            .background(colors.surface2)
            .border(0.5.dp, colors.hairline, RavenShapes.SmallShape),
    ) {
        RavenImage(
            url = url,
            siteId = resolvedSiteId,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
private fun DownloadRowTrailingActions(
    model: RavenDownloadRowUiModel,
    compact: Boolean,
    onPrimaryAction: (() -> Unit)?,
    onSecondaryAction: (() -> Unit)?,
    onOverflowClick: (() -> Unit)?,
) {
    val colors = LocalRavenColors.current
    val showSecondaryInline = !compact && !model.secondaryActionLabel.isNullOrBlank() && onSecondaryAction != null
    val overflowHandler = onOverflowClick ?: if (compact) onSecondaryAction else null
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (!model.primaryActionLabel.isNullOrBlank() && onPrimaryAction != null) {
            RavenTextButton(
                text = model.primaryActionLabel,
                onClick = onPrimaryAction,
                size = RavenButtonSize.Small,
                tone = RavenTextButtonTone.Accent,
            )
        }
        if (showSecondaryInline) {
            RavenTextButton(
                text = model.secondaryActionLabel.orEmpty(),
                onClick = onSecondaryAction,
                size = RavenButtonSize.Small,
                tone = RavenTextButtonTone.Neutral,
            )
        }
        if (overflowHandler != null && (compact || onOverflowClick != null)) {
            RavenIconButton(
                icon = RavenIcons.Outlined.MoreVert,
                contentDescription = "更多操作",
                onClick = overflowHandler,
                tint = colors.inkSecondary,
                iconSize = 18.dp,
            )
        }
    }
}
