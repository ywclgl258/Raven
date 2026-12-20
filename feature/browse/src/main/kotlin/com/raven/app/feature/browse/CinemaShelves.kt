package com.raven.app.feature.browse

import androidx.compose.runtime.Composable
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridScope
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.model.WatchProgress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenHorizontalShelf
import com.raven.app.core.designsystem.component.RavenRankedVideoCard
import com.raven.app.core.designsystem.component.RavenSectionHeader
import com.raven.app.core.designsystem.component.RavenVideoCard
import com.raven.app.core.designsystem.component.shelfCoverWidth
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.RavenSpacing
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.toSiteFeedRoute

internal fun LazyListScope.continueWatchingShelf(
    actions: HomeFeedActions,
    uiState: HomeUiState,
    navigator: BrowseNavigator,
) {
    if (uiState.continueWatching.isNotEmpty()) {
        item(key = "cinema_continue_watching", contentType = "shelf") { PlaybackShelf(actions, uiState, navigator) }
    }
}

internal fun LazyStaggeredGridScope.continueListeningShelf(
    actions: HomeFeedActions,
    uiState: HomeUiState,
    navigator: BrowseNavigator,
) {
    if (uiState.continueWatching.isNotEmpty()) {
        galleryShelf(key = "audio_continue_listening", contentType = "section") {
            PlaybackShelf(actions, uiState, navigator)
        }
    }
}

internal fun WatchProgress.listeningSubtitle(): String {
    val track = quality?.substringAfter("track:", "")?.toIntOrNull()?.takeIf { it >= 0 }
    val label = title.substringAfter('\n', "").ifBlank { track?.let { "第 ${it + 1} 轨" }.orEmpty() }
    val path = label.replace(" · ", " / ")
    return listOf(RavenFormatters.formatDurationMs(positionMs), path).filter(String::isNotBlank).joinToString(" · ")
}

@Composable
private fun PlaybackShelf(actions: HomeFeedActions, uiState: HomeUiState, navigator: BrowseNavigator) {
    val audio = uiState.isAudioHome
    RavenHorizontalShelf(
        title = if (audio) "继续收听" else "继续观看",
        subtitle = if (audio) "打开作品后点播放续听" else "上次未看完的视频",
        actionLabel = "历史记录",
        onActionClick = navigator::openHistory,
        modifier = Modifier
            .padding(bottom = 10.dp)
            .testTag(if (audio) "home_continue_listening_shelf" else "home_continue_watching_shelf"),
    ) {
        items(uiState.continueWatching, key = { "cw_${it.compositeKey}" }, contentType = { "continue_watching" }) { wp ->
            val item = MediaItem(
                siteId = wp.siteId,
                id = wp.mediaId,
                url = wp.url,
                kind = if (audio) MediaKind.AUDIO else MediaKind.VIDEO,
                title = if (audio) wp.title.substringBefore('\n') else wp.title,
                coverUrl = wp.coverUrl,
                durationSeconds = (wp.durationMs / 1000L).toInt().takeIf { it > 0 },
            )
            RavenVideoCard(
                item = item,
                onClick = { navigator.openMedia(item) },
                onLongClick = { actions.onItemLongClick(item) },
                progressFraction = wp.progressFraction.coerceAtLeast(0.03f),
                subtitleOverride = if (audio) wp.listeningSubtitle()
                    else formatContinueWatchingSubtitle(wp.positionMs, wp.durationMs),
                modifier = Modifier.width(item.siteId.shelfCoverWidth(214.dp)),
            )
        }
    }
}

internal fun LazyListScope.cinemaSectionShelves(
    actions: HomeFeedActions,
    uiState: HomeUiState,
    navigator: BrowseNavigator,
) {
    uiState.sections.forEach { section ->
        val seeAll = section.seeAllRequest
        item(key = "cinema_section_${section.id}", contentType = "shelf") {
            RavenHorizontalShelf(
                title = section.title,
                subtitle = section.subtitle.ifBlank { null },
                actionLabel = if (seeAll != null) "查看全部" else null,
                onActionClick = seeAll?.let { req ->
                    { navigator.openSiteFeed(req.toSiteFeedRoute(title = section.title)) }
                },
                modifier = Modifier
                    .padding(bottom = 10.dp)
                    .testTag(
                        if (section.isRanked) "home_top10_shelf" else "home_shelf_${section.id}",
                    ),
            ) {
                if (section.isRanked) {
                    itemsIndexed(
                        items = section.items.take(10),
                        key = { idx, item -> "rank_${section.id}_${idx}_${item.browseKey}" },
                        contentType = { _, _ -> "ranked_card" },
                    ) { index, item ->
                        RavenRankedVideoCard(
                            rank = index + 1,
                            item = item,
                            onClick = { navigator.openMedia(item) },
                            onLongClick = { actions.onItemLongClick(item) },
                            progressFraction = uiState.watchProgressMap[item.id],
                            badgeText = item.extra["badge"],
                        )
                    }
                } else {
                    items(
                        items = section.items,
                        key = { "sec_${section.id}_${it.browseKey}" },
                        contentType = { "video_card" },
                    ) { item ->
                        RavenVideoCard(
                            item = item,
                            onClick = { navigator.openMedia(item) },
                            onLongClick = { actions.onItemLongClick(item) },
                            progressFraction = uiState.watchProgressMap[item.id],
                            badgeText = item.extra["badge"],
                            modifier = Modifier.width(item.siteId.shelfCoverWidth(210.dp)),
                        )
                    }
                }
            }
        }
    }
}

internal fun LazyListScope.cinemaPrimaryRows(
    actions: HomeFeedActions,
    uiState: HomeUiState,
    activeSite: SiteDescriptor,
    navigator: BrowseNavigator,
    isAudioSite: Boolean,
    gridColumns: Int,
    primaryRows: List<List<MediaItem>>,
) {
    if (primaryRows.isNotEmpty()) {
        item(key = "cinema_latest_grid_header", contentType = "section_header") {
            RavenSectionHeader(
                title = if (isAudioSite) "更多音声" else "更多精彩",
                subtitle = "${activeSite.displayName} · 持续更新",
            )
        }

        itemsIndexed(
            items = primaryRows,
            key = { rowIdx, row -> "vrow_${rowIdx}_${row.first().browseKey}" },
            contentType = { _, _ -> "video_row" },
        ) { _, rowItems ->
            val rowMotion = if (LocalMotionReduced.current) Modifier else Modifier.animateItem(fadeInSpec = null)
            Row(
                modifier = rowMotion
                    .fillMaxWidth()
                    .padding(horizontal = RavenSpacing.ScreenHorizontal),
                horizontalArrangement = Arrangement.spacedBy(RavenSpacing.Item),
            ) {
                rowItems.forEach { item ->
                    RavenVideoCard(
                        item = item,
                        onClick = { navigator.openMedia(item) },
                        onLongClick = { actions.onItemLongClick(item) },
                        progressFraction = uiState.watchProgressMap[item.id],
                        badgeText = item.extra["badge"],
                        modifier = Modifier.weight(1f),
                    )
                }
                repeat(gridColumns - rowItems.size) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }

        item(key = "cinema_pagination_footer", contentType = "footer") {
            BrowsePaginationFooter(
                isLoadingMore = uiState.isLoadingMore,
                errorMessage = uiState.paginationErrorMessage,
                hasMore = uiState.hasMore,
                onRetry = actions.onLoadNextPage,
            )
        }
    }
}
