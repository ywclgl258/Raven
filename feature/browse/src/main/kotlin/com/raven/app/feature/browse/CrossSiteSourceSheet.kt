package com.raven.app.feature.browse

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.component.RavenTriStateCheckbox
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun CrossSiteGroup(
    draft: Set<SiteId>,
    kind: MediaKind,
    kindSites: List<SiteDescriptor>,
    kindIds: Set<SiteId>,
    selectedCount: Int,
    onDraftChange: (Set<SiteId>) -> Unit,
) {
    val colors = LocalRavenColors.current
    RavenGroupedSection(
        title = "${kind.displayLabel()} · $selectedCount/${kindIds.size}",
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onDraftChange(toggleCategory(draft, kindIds)) }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            RavenTriStateCheckbox(
                state = when (selectedCount) {
                    0 -> ToggleableState.Off
                    kindIds.size -> ToggleableState.On
                    else -> ToggleableState.Indeterminate
                },
                onClick = null,
            )
            Text(
                text = "全选${kind.displayLabel()}",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.inkPrimary,
                fontWeight = FontWeight.Medium,
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = "$selectedCount/${kindIds.size}",
                style = MaterialTheme.typography.labelMedium.tabular(),
                color = colors.inkSecondary,
            )
        }
        RavenGroupedDivider()
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            kindSites.forEach { site ->
                RavenFilterChip(
                    label = site.shortName,
                    selected = site.id in draft,
                    onClick = {
                        onDraftChange(if (site.id in draft) draft - site.id else draft + site.id)
                    },
                    modifier = Modifier.testTag("source_site_${site.id.value}"),
                )
            }
        }
    }
}

/**
 * 跨站搜索来源面板：按大分类分组展示全部可搜索站点，支持分类级全选/取消与逐站多选，
 * 应用后一次写回选择，避免逐站切换造成多次持久化。
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun CrossSiteSourceSheet(
    sites: List<SiteDescriptor>,
    selectedIds: List<SiteId>,
    onApply: (List<SiteId>) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val allIds = remember(sites) { sites.map { it.id }.toSet() }
    var draft by remember(selectedIds) { mutableStateOf(selectedIds.toSet()) }

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "搜索来源",
        subtitle = "已选 ${draft.size} / ${allIds.size} 个站点 · 可按分类或单站选择",
        trailingAction = {
            RavenTextButton(
                text = "全选",
                onClick = { draft = allIds },
                size = RavenButtonSize.Small,
            )
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 520.dp)
                .verticalScroll(rememberScrollState())
                .testTag("cross_site_source_sheet"),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            MediaKind.entries.forEach { kind ->
                val kindSites = sites.filter { it.primaryKind == kind }
                if (kindSites.isEmpty()) return@forEach
                val kindIds = kindSites.map { it.id }.toSet()
                val selectedCount = kindIds.count { it in draft }
                CrossSiteGroup(draft, kind, kindSites, kindIds, selectedCount, { draft = it })
            }

            Spacer(Modifier.height(4.dp))
            RavenPrimaryButton(
                text = if (draft.isEmpty()) "至少选择 1 个站点" else "应用 · ${draft.size} 个站点",
                onClick = { onApply(sites.map { it.id }.filter { it in draft }) },
                enabled = draft.isNotEmpty(),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

internal fun toggleCategory(current: Set<SiteId>, kindIds: Set<SiteId>): Set<SiteId> =
    if (current.containsAll(kindIds)) current - kindIds else current + kindIds
