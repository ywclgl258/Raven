package com.raven.app.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenCheckbox
import com.raven.app.core.designsystem.component.RavenRadioButton
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.model.SiteId
import com.raven.app.core.designsystem.theme.RavenExtendedColors

@Composable
internal fun SubscriptionSiteOption(
    colors: RavenExtendedColors,
    coverage: SubscriptionCoverage,
    selectedSiteIds: Set<SiteId>,
    site: SiteFilterOption,
    onToggleSite: (SiteId) -> Unit,
) {
    val feedback = LocalRavenFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val selected = site.siteId in selectedSiteIds
    val role = if (coverage == SubscriptionCoverage.SINGLE) {
        Role.RadioButton
    } else {
        Role.Checkbox
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RavenShapes.ControlShape)
            .background(
                if (selected) colors.crimson.copy(alpha = 0.12f) else colors.surface1,
            )
            .border(
                width = 0.5.dp,
                color = if (selected) colors.crimson.copy(alpha = 0.45f) else colors.hairline,
                shape = RavenShapes.ControlShape,
            )
            .ravenSpringPress(interactionSource = interactionSource)
            .clickable(interactionSource = interactionSource, indication = LocalIndication.current, role = role) {
                feedback.perform(RavenFeedbackEffect.TAP)
                onToggleSite(site.siteId)
            }
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag("subscription_site_${site.siteId.value}"),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = site.label,
                style = MaterialTheme.typography.titleSmall,
                color = colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = site.siteId.value,
                style = MaterialTheme.typography.labelSmall,
                color = colors.inkSecondary,
                maxLines = 1,
            )
        }
        if (coverage == SubscriptionCoverage.SINGLE) {
            RavenRadioButton(
                selected = selected,
                onClick = null,
            )
        } else {
            RavenCheckbox(
                checked = selected,
                onCheckedChange = null,
            )
        }
    }
}

@Composable
internal fun SubscriptionSiteOptions(
    colors: RavenExtendedColors,
    eligibleSites: List<SiteFilterOption>,
    selectableSites: List<SiteFilterOption>,
    coverage: SubscriptionCoverage,
    selectedSiteIds: Set<SiteId>,
    onToggleSite: (SiteId) -> Unit,
) {
    when (coverage) {
        SubscriptionCoverage.ALL -> {
            Text(
                text = "将订阅所有支持在线标签搜索的站点（共 ${eligibleSites.size} 个）。",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.inkSecondary,
            )
        }

        SubscriptionCoverage.SINGLE,
        SubscriptionCoverage.MULTI,
        -> {
            Text(
                text = if (coverage == SubscriptionCoverage.SINGLE) {
                    "选择一个站点"
                } else {
                    "选择至少两个站点"
                },
                style = MaterialTheme.typography.labelLarge,
                color = colors.inkPrimary,
            )
            if (selectableSites.isEmpty()) {
                Text(
                    text = "暂无可选站点",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.inkSecondary,
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 240.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(
                        items = selectableSites,
                        key = { it.siteId.value },
                    ) { site ->
                        SubscriptionSiteOption(colors, coverage, selectedSiteIds, site, onToggleSite)
                    }
                }
            }
        }
    }
}
