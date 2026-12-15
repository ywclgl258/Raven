package com.raven.app.feature.reader

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.component.RavenWorkPrimaryAction
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.model.GalleryDetail

@Composable
internal fun GalleryReadActions(
    uiState: GalleryDetailUiState,
    detail: GalleryDetail,
    onOpenReader: (startPage: Int, offlineOnly: Boolean) -> Unit,
    onRead: () -> Unit,
) {
    val offline: (@Composable () -> Unit)? = if (!uiState.isLocal && !uiState.offlineOnly && uiState.canOpenOffline) {
        {
            RavenSecondaryButton(
                text = "离线读",
                leadingIcon = RavenIcons.Outlined.OfflinePin,
                size = RavenButtonSize.Large,
                onClick = { onOpenReader(uiState.offlineOpenPage, true) },
            )
        }
    } else null
    if (uiState.hasReadableContent(detail)) {
        RavenWorkPrimaryAction(
            text = uiState.primaryCtaLabel,
            icon = RavenIcons.Outlined.AutoStories,
            onClick = onRead,
            modifier = Modifier.testTag(ReaderTestTags.GALLERY_DETAIL_PRIMARY_CTA),
            secondary = offline,
        )
    } else {
        offline?.invoke()
    }
}

internal fun GalleryDetailUiState.hasReadableContent(work: GalleryDetail): Boolean =
    work.pageCount > 0 || work.pages.isNotEmpty() ||
        (!offlineOnly && !work.chaptersUrl.isNullOrBlank() && (chapters.isNotEmpty() || resumeTarget != null))
