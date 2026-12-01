package com.raven.app.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenRadioButton
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SmartShelfRule

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LegacySmartShelfFilters(
    selectedRule: SmartShelfRule,
    selectedKind: MediaKind?,
    selectedSiteId: SiteId?,
    siteOptions: List<SiteFilterOption>,
    onSelectRule: (SmartShelfRule) -> Unit,
    onSelectKind: (MediaKind?) -> Unit,
    onSelectSite: (SiteId?) -> Unit,
) {
    val colors = LocalRavenColors.current
    RavenGroupedSection(title = "聚合规则") {
        SmartShelfRule.entries.forEachIndexed { index, rule ->
            if (index > 0) RavenGroupedDivider()
            val selected = selectedRule == rule
            RavenGroupedRow(
                title = rule.displayLabel(),
                subtitle = rule.description(),
                onClick = { onSelectRule(rule) },
                trailingContent = {
                    RavenRadioButton(
                        selected = selected,
                        onClick = null,
                    )
                },
            )
        }
    }

    RavenGroupedSection(title = "内容类型（可选）") {
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LibraryMediaFilter.entries.forEach { option ->
                RavenFilterChip(
                    label = option.label,
                    selected = selectedKind == option.mediaKind,
                    onClick = { onSelectKind(option.mediaKind) },
                )
            }
        }
    }

    RavenGroupedSection(title = "限定站点（可选）") {
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RavenFilterChip(
                label = "全部站点",
                selected = selectedSiteId == null,
                onClick = { onSelectSite(null) },
            )
            val filteredSites = remember(siteOptions, selectedKind) {
                if (selectedKind == null) {
                    siteOptions
                } else {
                    siteOptions.filter { it.primaryKind == null || it.primaryKind == selectedKind }
                }
            }
            filteredSites.forEach { site ->
                RavenFilterChip(
                    label = site.label,
                    selected = selectedSiteId == site.siteId,
                    onClick = { onSelectSite(site.siteId) },
                )
            }
        }
    }
}

internal fun buildSuggestedSmartShelfName(
    rule: SmartShelfRule,
    mediaKind: MediaKind?,
    siteLabel: String?,
): String = buildList {
    siteLabel?.takeIf { it.isNotBlank() }?.let { add(it) }
    mediaKind?.let { add(it.displayLabel()) }
    add(
        when (rule) {
            SmartShelfRule.UNFINISHED -> "未看完"
            SmartShelfRule.OFFLINE_UNSEEN -> "已离线未看"
            SmartShelfRule.RECENT -> "近 30 天新增"
        },
    )
}.joinToString(" · ")
