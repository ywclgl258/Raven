package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenCompactTagPill
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.SiteDescriptor

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TrendingTagSection(
    activeSite: SiteDescriptor?,
    trendingTags: List<SearchTrendingTag>,
    onSelectTagSlug: (String) -> Unit,
) {
    val colors = LocalRavenColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .testTag("search_trending_tags_section"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = RavenIcons.Filled.LocalFireDepartment,
                contentDescription = null,
                tint = colors.crimson,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = stringResource(R.string.browse_search_trending_tags),
                style = MaterialTheme.typography.titleSmall,
                color = colors.inkPrimary,
            )
            activeSite?.shortName?.let { siteName ->
                Text(
                    text = "· $siteName",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.inkTertiary,
                )
            }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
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
}
