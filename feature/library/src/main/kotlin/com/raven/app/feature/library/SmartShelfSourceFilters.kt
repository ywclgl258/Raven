package com.raven.app.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.model.SmartShelfFilterSpec

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ShelfSiteAndKindFilters(
    filter: SmartShelfFilterSpec,
    sites: List<SiteFilterOption>,
    onChange: (SmartShelfFilterSpec) -> Unit,
) {
    RavenGroupedSection(title = "站点与内容类型") {
        FlowRow(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            sites.forEach { site ->
                val id = site.siteId.value
                RavenFilterChip(
                    label = site.label,
                    selected = id in filter.siteIds,
                    onClick = { onChange(filter.copy(siteIds = filter.siteIds.toggled(id))) },
                )
            }
        }
        FlowRow(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LibraryMediaFilter.entries.forEach { option ->
                val kind = option.mediaKind ?: return@forEach
                RavenFilterChip(
                    label = option.label,
                    selected = kind.name in filter.mediaKinds,
                    onClick = { onChange(filter.copy(mediaKinds = filter.mediaKinds.toggled(kind.name))) },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ShelfCompletionFilters(
    filter: SmartShelfFilterSpec,
    onChange: (SmartShelfFilterSpec) -> Unit,
) {
    RavenGroupedSection(title = "离线与完成状态") {
        RavenGroupedSwitchRow(
            title = "仅显示离线作品",
            checked = filter.offlineOnly,
            onCheckedChange = { onChange(filter.copy(offlineOnly = it)) },
        )
        FlowRow(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("ANY" to "不限", "UNFINISHED" to "未完成", "COMPLETED" to "已完成").forEach { (value, label) ->
                RavenFilterChip(
                    label = label,
                    selected = filter.completedState.ifBlank { "ANY" } == value,
                    onClick = { onChange(filter.copy(completedState = value)) },
                )
            }
        }
    }
}
