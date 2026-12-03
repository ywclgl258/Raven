package com.raven.app.feature.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenAnimatedLabel
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenPrimaryButtonVariant
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.component.RavenSecondaryButtonVariant
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.RavenRoute

@Composable
internal fun RowScope.GalleryReadAction(
    uiState: GalleryDetailUiState,
    detail: GalleryDetail,
    onOpenReader: (startPage: Int, offlineOnly: Boolean) -> Unit,
    onOpenResumeTarget: (GalleryResumeTarget) -> Unit,
) {
    if (detail.pageCount > 0 || detail.pages.isNotEmpty()) {
        RavenPrimaryButton(
            text = uiState.primaryCtaLabel,
            onClick = {
                val target = uiState.resumeTarget
                if (target != null) {
                    onOpenResumeTarget(target)
                } else {
                    onOpenReader(uiState.resumeStartPage, uiState.isLocal)
                }
            },
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .testTag(ReaderTestTags.GALLERY_DETAIL_PRIMARY_CTA),
            variant = RavenPrimaryButtonVariant.Cta,
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 13.dp),
        ) {
            Icon(
                imageVector = RavenIcons.Filled.PlayArrow,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            // 「继续阅读 (第 5 页)」会随位置更新，做一个短促替换，避免数字突兀跳变。
            RavenAnimatedLabel(
                text = uiState.primaryCtaLabel,
                contentAlignment = Alignment.CenterStart,
            ) { label ->
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge.tabular().copy(fontWeight = FontWeight.Bold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
internal fun RowScope.GalleryOfflineReadAction(
    uiState: GalleryDetailUiState,
    onOpenReader: (startPage: Int, offlineOnly: Boolean) -> Unit,
) {
    if (uiState.isLocal || uiState.offlineOnly || !uiState.canOpenOffline) return
    RavenSecondaryButton(
        text = "离线读",
        leadingIcon = RavenIcons.Outlined.OfflinePin,
        variant = RavenSecondaryButtonVariant.Surface1,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 13.dp),
        onClick = {
            // The offline copy belongs to the current chapter.
            val progress = uiState.readingProgress
            val startPage = progress?.currentPage?.takeIf { !progress.completed && it > 0 }
                ?: RavenRoute.Reader.UNSPECIFIED_START_PAGE
            onOpenReader(startPage, true)
        },
    )
}

@Composable
internal fun GalleryReadActions(
    uiState: GalleryDetailUiState,
    detail: GalleryDetail,
    onOpenReader: (startPage: Int, offlineOnly: Boolean) -> Unit,
    onOpenResumeTarget: (GalleryResumeTarget) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GalleryReadAction(uiState, detail, onOpenReader, onOpenResumeTarget)

        GalleryOfflineReadAction(uiState, onOpenReader)
    }
}
