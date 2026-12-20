package com.raven.app.feature.reader

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.raven.app.core.designsystem.component.RavenButton
import com.raven.app.core.designsystem.component.RavenButtonConfig
import com.raven.app.core.designsystem.component.RavenButtonEmphasis
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenButtonTone
import com.raven.app.core.designsystem.component.RavenGlassButtonStyle
import com.raven.app.core.designsystem.component.RavenWorkPrimaryAction
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.model.GalleryDetail

@Composable
internal fun GalleryReadActions(
    uiState: GalleryDetailUiState,
    detail: GalleryDetail,
    actions: GalleryHeroActions,
) {
    val offline: (@Composable () -> Unit)? = if (!uiState.isLocal && !uiState.offlineOnly && uiState.canOpenOffline) {
        {
            RavenButton(
                text = "离线读",
                onClick = { actions.onOpenReader(uiState.offlineOpenPage, true) },
                emphasis = RavenButtonEmphasis.Medium,
                tone = RavenButtonTone.Neutral,
                size = RavenButtonSize.Large,
                config = RavenButtonConfig(
                    leadingIcon = RavenIcons.Outlined.OfflinePin,
                    glassStyle = RavenGlassButtonStyle.Glass,
                ),
            )
        }
    } else null
    if (uiState.hasReadableContent(detail)) {
        RavenWorkPrimaryAction(
            text = uiState.primaryCtaLabel,
            icon = RavenIcons.Outlined.AutoStories,
            onClick = actions.onRead,
            modifier = Modifier.testTag(ReaderTestTags.GALLERY_DETAIL_PRIMARY_CTA),
            secondary = offline,
        )
    } else if (uiState.offerAlternative && detail.item.title.isNotBlank()) {
        RavenWorkPrimaryAction(
            text = "查找同名作品",
            icon = RavenIcons.Outlined.Search,
            onClick = actions.onFindSameWork,
            modifier = Modifier.testTag(ReaderTestTags.GALLERY_FIND_ALTERNATIVE),
            secondary = offline,
        )
    } else {
        offline?.invoke()
    }
}

internal fun GalleryDetailUiState.hasReadableContent(work: GalleryDetail): Boolean =
    work.pageCount > 0 || work.pages.isNotEmpty() ||
        (!offlineOnly && !work.chaptersUrl.isNullOrBlank() && (chapters.isNotEmpty() || resumeTarget != null))

internal val GalleryDetailUiState.offerAlternative: Boolean
    get() = !offlineOnly && !isLocal && detail?.let { it.item.chapterRestriction != null && !hasReadableContent(it) } == true
