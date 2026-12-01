package com.raven.app.feature.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.model.SiteDescriptor

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TrendingTagSection(
    activeSite: SiteDescriptor?,
    trendingTags: List<SearchTrendingTag>,
    onSelectTagSlug: (String) -> Unit,
) {
    val feedback = LocalRavenFeedback.current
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
                text = "当前热门标签",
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
                Row(
                    modifier = Modifier
                        .heightIn(min = 36.dp)
                        .clip(RavenShapes.PillShape)
                        .background(colors.crimson.copy(alpha = 0.12f))
                        .border(0.5.dp, colors.crimson.copy(alpha = 0.30f), RavenShapes.PillShape)
                        .ravenSpringPress()
                        .clickable(role = Role.Button) {
                            feedback.perform(RavenFeedbackEffect.TAP)
                            onSelectTagSlug(tag.slug)
                        }
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                        .testTag("trending_tag_${tag.slug}"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Text(
                        text = "#",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                        color = colors.crimson,
                    )
                    Text(
                        text = tag.localizedName,
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.inkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
