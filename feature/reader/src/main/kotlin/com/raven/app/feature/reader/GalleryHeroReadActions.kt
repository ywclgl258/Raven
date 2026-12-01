package com.raven.app.feature.reader

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenAnimatedLabel
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenPrimaryButtonVariant
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenFrostedSurface
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.model.GalleryDetail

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
                .heightIn(min = 50.dp)
                .testTag(ReaderTestTags.GALLERY_DETAIL_PRIMARY_CTA),
            variant = RavenPrimaryButtonVariant.Cta,
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 13.dp),
        ) {
            Icon(
                imageVector = RavenIcons.Filled.PlayArrow,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
            )
            Spacer(modifier = Modifier.width(6.dp))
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
    val colors = LocalRavenColors.current
    val reduceTransparency = LocalReduceTransparency.current
    val feedback = LocalRavenFeedback.current
    if (!uiState.isLocal && uiState.canOpenOffline) {
        Box(
            modifier = Modifier
                .heightIn(min = 50.dp)
                .ravenSpringPress()
                .ravenFrostedSurface(
                    reduceTransparency = reduceTransparency,
                    shape = RavenShapes.PillShape,
                )
                .clickable(role = Role.Button) {
                    feedback.perform(RavenFeedbackEffect.TAP)
                    // Never pass another chapter's resume page into the current chapter's offline reader.
                    val currentChapterProgress = uiState.readingProgress
                    val offlineStartPage = if (
                        currentChapterProgress != null &&
                        !currentChapterProgress.completed &&
                        currentChapterProgress.currentPage > 0
                    ) {
                        currentChapterProgress.currentPage
                    } else {
                        1
                    }
                    onOpenReader(offlineStartPage, true)
                }
                .padding(horizontal = 16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = RavenIcons.Outlined.OfflinePin,
                    contentDescription = null,
                    tint = colors.success,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = "离线读",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.inkPrimary,
                )
            }
        }
    }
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
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GalleryReadAction(uiState, detail, onOpenReader, onOpenResumeTarget)

        GalleryOfflineReadAction(uiState, onOpenReader)
    }
}
