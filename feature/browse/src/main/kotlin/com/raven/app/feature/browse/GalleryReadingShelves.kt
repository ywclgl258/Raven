package com.raven.app.feature.browse

import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridScope
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenGalleryCard
import com.raven.app.core.designsystem.component.RavenHorizontalShelf
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.workId
import com.raven.app.core.model.workTitle

internal fun LazyStaggeredGridScope.resumeReadingCard(
    uiState: HomeUiState,
    navigator: BrowseNavigator,
) {
    val resume = uiState.resumeReading
    if (resume != null) {
        item(
            key = "gallery_resume_card_${resume.compositeKey}",
            span = StaggeredGridItemSpan.FullLine,
        ) {
            CompactResumeReadingCard(
                progress = resume,
                onResumeClick = {
                    navigator.openReader(
                        siteId = resume.siteId,
                        mediaId = resume.mediaId,
                        url = resume.url,
                        startPage = resume.currentPage.coerceAtLeast(1),
                    )
                },
            )
        }
    }
}

internal fun LazyStaggeredGridScope.continueReadingShelf(
    actions: HomeFeedActions,
    uiState: HomeUiState,
    navigator: BrowseNavigator,
) {
    val additionalReading = if (uiState.resumeReading != null) uiState.continueReading.drop(1) else emptyList()
    if (additionalReading.isNotEmpty()) {
        item(
            key = "gallery_continue_reading_shelf",
            span = StaggeredGridItemSpan.FullLine,
        ) {
            RavenHorizontalShelf(
                title = "继续阅读",
                subtitle = "更多未读完的作品",
                actionLabel = "历史记录",
                onActionClick = navigator::openHistory,
                modifier = Modifier.testTag("home_continue_reading_shelf"),
            ) {
                items(
                    items = additionalReading,
                    key = { "cr_${it.siteId.value}:${it.workId}" },
                ) { progress ->
                    val workTitle = progress.workTitle
                    val chapterTitle = progress.title.takeIf {
                        (progress.seriesId != null || progress.workId != progress.mediaId) &&
                            it.isNotBlank() && it != workTitle
                    }
                    val readingItem = MediaItem(
                        siteId = progress.siteId,
                        id = progress.mediaId,
                        url = progress.url,
                        kind = progress.kind,
                        title = workTitle,
                        coverUrl = progress.coverUrl,
                        pageCount = progress.totalPages,
                    )
                    val badge = chapterTitle ?: progress.kind.displayLabel()
                    RavenGalleryCard(
                        item = readingItem,
                        onClick = {
                            navigator.openReader(
                                siteId = progress.siteId,
                                mediaId = progress.mediaId,
                                url = progress.url,
                                startPage = progress.currentPage.coerceAtLeast(1),
                            )
                        },
                        onLongClick = { actions.onItemLongClick(readingItem) },
                        aspectRatioOverride = 0.72f,
                        progressFraction = progress.progressFraction,
                        badgeText = badge,
                        modifier = Modifier.width(148.dp),
                    )
                }
            }
        }
    }
}
