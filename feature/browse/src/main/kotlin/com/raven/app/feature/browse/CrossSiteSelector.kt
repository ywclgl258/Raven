package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.triStateToggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenSectionHeader
import com.raven.app.core.designsystem.component.RavenTriStateCheckbox
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId

internal fun groupSearchSources(sites: List<SiteDescriptor>) =
    sites.groupBy { it.primaryKind }.toSortedMap()

@Composable
internal fun CrossSiteSourcesButton(selected: Int, available: Int, onClick: () -> Unit) {
    val selection = stringResource(R.string.browse_search_sources_selected, selected, available)
    RavenFilterChip(
        label = stringResource(R.string.browse_search_sources_count, selected),
        leadingIcon = RavenIcons.Outlined.Public,
        selected = selected != available,
        enabled = available > 0,
        onClick = onClick,
        modifier = Modifier.testTag("cross_site_source_chip").semantics { stateDescription = selection },
    )
}

@Composable
internal fun CrossSiteQuickKinds(
    searchableSites: List<SiteDescriptor>,
    selectedSiteIds: List<SiteId>,
    onSelectAll: () -> Unit,
    onToggleKind: (MediaKind) -> Unit,
) {
    val groups = remember(searchableSites) { groupSearchSources(searchableSites) }
    val selected = remember(selectedSiteIds) { selectedSiteIds.toSet() }
    Column(Modifier.testTag("cross_site_quick_kind_bar")) {
        RavenSectionHeader(
            title = stringResource(R.string.browse_search_kinds),
            actionLabel = stringResource(R.string.browse_search_all),
            showActionChevron = false,
            onActionClick = onSelectAll.takeIf { selected.size != searchableSites.size },
            modifier = Modifier.testTag("cross_site_select_all"),
        )
        RavenGroupedSection(Modifier.padding(horizontal = 16.dp)) {
            SourceGrid {
                groups.forEach { (kind, sites) ->
                    val count = sites.count { it.id in selected }
                    SourceChoice(
                        label = kind.displayLabel(),
                        count = count,
                        total = sites.size,
                        enabled = count != sites.size || count < selected.size,
                        onClick = { onToggleKind(kind) },
                        modifier = it.testTag("cross_kind_chip_${kind.name.lowercase()}"),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SourceGrid(modifier: Modifier = Modifier, content: @Composable (Modifier) -> Unit) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val density = LocalDensity.current
        val columns = (maxWidth / (154.dp * density.fontScale)).toInt().coerceIn(1, 3)
        // Round down so two half-width cells still share an odd number of pixels.
        val cellWidth = with(density) { (constraints.maxWidth / columns).toDp() }
        FlowRow(Modifier.fillMaxWidth(), maxItemsInEachRow = columns) {
            content(Modifier.width(cellWidth))
        }
    }
}

@Composable
internal fun SourceChoice(
    label: String,
    count: Int,
    total: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    showCount: Boolean = true,
) {
    val state = when (count) {
        0 -> ToggleableState.Off
        total -> ToggleableState.On
        else -> ToggleableState.Indeterminate
    }
    val colors = LocalRavenColors.current
    Row(
        modifier.heightIn(min = 48.dp)
            .triStateToggleable(state, enabled, Role.Checkbox, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        RavenTriStateCheckbox(state = state, onClick = null, enabled = enabled)
        Text(
            text = label,
            color = colors.inkPrimary,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
        if (showCount) {
            Text(
                text = stringResource(R.string.browse_search_kind_count, count, total),
                style = MaterialTheme.typography.labelMedium.tabular(),
                color = colors.inkSecondary,
            )
        }
    }
}
