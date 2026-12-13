package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenCompactTagPill
import com.raven.app.core.designsystem.component.RavenSectionHeader

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun TrendingTagSection(
    trendingTags: List<SearchTrendingTag>,
    ranking: List<SearchTrendingTag>,
    onSelectTagSlug: (String) -> Unit,
) {
    var showRanking by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().testTag("search_trending_tags_section")) {
        RavenSectionHeader(
            title = stringResource(R.string.browse_search_trending_tags),
            actionLabel = stringResource(R.string.browse_search_ranking),
            onActionClick = if (ranking.isEmpty()) null else ({ showRanking = true }),
        )
        FlowRow(
            modifier = Modifier.padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            trendingTags.forEach { tag ->
                RavenCompactTagPill(
                    label = "#${tag.localizedName}",
                    onClick = { onSelectTagSlug(tag.slug) },
                    modifier = Modifier.testTag("trending_tag_${tag.slug}"),
                )
            }
        }
    }
    if (showRanking && ranking.isNotEmpty()) {
        RavenBottomSheet(
            title = stringResource(R.string.browse_search_ranked_tags),
            onDismissRequest = { showRanking = false },
        ) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                RankedTagsSection(ranking) {
                    showRanking = false
                    onSelectTagSlug(it)
                }
            }
        }
    }
}
