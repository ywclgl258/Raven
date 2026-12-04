package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenGalleryCard
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenRankedVideoCard
import com.raven.app.core.designsystem.component.RavenSectionHeader
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteDescriptor

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HotWorksShelf(
    activeSite: SiteDescriptor?,
    hotWorksRanking: List<MediaItem>,
    watchProgressMap: Map<String, Float>,
    readingProgressMap: Map<String, Float>,
    onOpenMedia: (MediaItem) -> Unit,
    onLongClickMedia: (MediaItem) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("search_hot_works_section"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        RavenSectionHeader(
            title = stringResource(R.string.browse_search_discovery_works),
            subtitle = activeSite?.shortName?.let { stringResource(R.string.browse_search_discovery_works_source, it) },
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            itemsIndexed(
                items = hotWorksRanking,
                key = { idx, media -> "hot_work_${idx + 1}_${media.compositeKey}" },
            ) { idx, media ->
                val rank = idx + 1
                if (media.kind.isVideo) {
                    RavenRankedVideoCard(
                        rank = rank,
                        item = media,
                        onClick = { onOpenMedia(media) },
                        onLongClick = { onLongClickMedia(media) },
                        progressFraction = watchProgressMap[media.compositeKey],
                        badgeText = media.extra["badge"],
                    )
                } else {
                    RavenGalleryCard(
                        item = media,
                        onClick = { onOpenMedia(media) },
                        onLongClick = { onLongClickMedia(media) },
                        progressFraction = readingProgressMap[media.compositeKey],
                        badgeText = "#$rank",
                        modifier = Modifier.width(142.dp),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RankedTagsSection(
    hotTagRanking: List<SearchTrendingTag>,
    onSelectTagSlug: (String) -> Unit,
) {
    RavenGroupedSection(
        title = stringResource(R.string.browse_search_ranked_tags),
        footer = stringResource(R.string.browse_search_ranked_tags_description),
        modifier = Modifier
            .padding(horizontal = 16.dp)
            .testTag("search_hot_tag_ranking_section"),
    ) {
        hotTagRanking.forEachIndexed { idx, tag ->
            if (idx > 0) RavenGroupedDivider()
            RavenGroupedRow(
                title = tag.localizedName,
                subtitle = if (tag.localizedName != tag.slug) tag.slug else null,
                value = "热度 ${tag.count}",
                showChevron = true,
                onClick = { onSelectTagSlug(tag.slug) },
                trailingContent = {
                    RavenStatusPill(
                        text = "#${tag.rank}",
                        tone = if (tag.rank <= 3) RavenStatusTone.ACCENT else RavenStatusTone.NEUTRAL,
                    )
                },
                modifier = Modifier.testTag("hot_tag_rank_${tag.rank}"),
            )
        }
    }
}
