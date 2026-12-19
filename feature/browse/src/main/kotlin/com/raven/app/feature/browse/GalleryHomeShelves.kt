package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridScope
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenGalleryCard
import com.raven.app.core.designsystem.component.RavenHorizontalShelf
import com.raven.app.core.designsystem.theme.RavenSpacing
import com.raven.app.core.model.FeedSection
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.toSiteFeedRoute

internal fun LazyStaggeredGridScope.gallerySectionShelves(
    sections: List<FeedSection>,
    uiState: HomeUiState,
    actions: HomeFeedActions,
    navigator: BrowseNavigator,
) {
    sections.forEach { section ->
        val route = section.seeAllRequest?.toSiteFeedRoute(title = section.title)
        galleryShelf(key = "gallery_section_${section.id}", contentType = "section") {
            RavenHorizontalShelf(
                title = section.title,
                subtitle = section.subtitle.ifBlank { null },
                actionLabel = if (route != null) stringResource(R.string.browse_site_see_all) else null,
                onActionClick = route?.let { { navigator.openSiteFeed(it) } },
            ) {
                if (section.isRanked && section.subtitle.contains("榜暂不可用")) {
                    item { RavenFilterChip("重试原榜", false, actions.onRefresh, enabled = !uiState.isRefreshing) }
                }
                items(section.items, key = { it.browseKey }, contentType = { "media" }) { item ->
                    RavenGalleryCard(
                        item = item,
                        modifier = Modifier.width(156.dp),
                        onClick = { navigator.openMedia(item) },
                        onLongClick = { actions.onItemLongClick(item) },
                        progressFraction = uiState.galleryProgress(item),
                        badgeText = item.galleryBadge,
                    )
                }
            }
        }
    }
}

internal fun HomeUiState.galleryProgress(item: MediaItem): Float? =
    if (item.kind.isAudio) watchProgressMap[item.id] else readingProgressMap[item.id]

internal val GalleryGridInset = RavenSpacing.ScreenHorizontal

/** A full-line shelf owns its 16 dp content padding. Let its scroll viewport reach both screen edges. */
internal fun LazyStaggeredGridScope.galleryShelf(key: String, contentType: String, content: @Composable () -> Unit) {
    item(key = key, contentType = contentType, span = StaggeredGridItemSpan.FullLine) {
        Box(Modifier.layout { measurable, constraints ->
            val inset = GalleryGridInset.roundToPx()
            val shelf = measurable.measure(constraints.offset(horizontal = 2 * inset))
            layout(constraints.maxWidth, shelf.height) { shelf.placeRelative(-inset, 0) }
        }) { content() }
    }
}

internal val MediaItem.galleryBadge: String?
    get() {
        val badge = extra["badge"]?.takeIf(String::isNotBlank)
        val access = extra["accessLabel"]?.takeIf(String::isNotBlank)
        return if (access != null && badge != null) "$badge · $access"
        else access ?: language?.takeIf(String::isNotBlank) ?: badge
    }
