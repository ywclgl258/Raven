package com.raven.app.shared.browse.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.raven.app.shared.browse.model.BrowseFilterState
import com.raven.app.shared.browse.model.BrowseMediaKind
import com.raven.app.shared.browse.model.BrowseSortOption
import com.raven.app.shared.designsystem.component.RavenBottomSheet
import com.raven.app.shared.designsystem.component.RavenDivider
import com.raven.app.shared.designsystem.component.RavenFilterChip
import com.raven.app.shared.designsystem.component.RavenPrimaryButton
import com.raven.app.shared.designsystem.component.RavenTextButton
import com.raven.app.shared.designsystem.theme.LocalRavenColors
import com.raven.app.shared.designsystem.theme.RavenSpacing

/**
 * Adaptive HarmonyOS v5.0 filter sheet controlling sort order, media kind, and tag facets.
 */
@Composable
fun BrowseFilterSheet(
    currentFilter: BrowseFilterState,
    availableSorts: List<BrowseSortOption>,
    availableTags: List<String>,
    onApply: (BrowseFilterState) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    var draft by remember(currentFilter) { mutableStateOf(currentFilter) }

    RavenBottomSheet(onDismissRequest = onDismiss, title = "筛选与排序") {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(RavenSpacing.Item),
        ) {
            if (availableSorts.isNotEmpty()) {
                SortChipSection(
                    sorts = availableSorts,
                    selectedKey = draft.sortKey,
                    onSelect = { key -> draft = draft.copy(sortKey = key) },
                )
            }
            KindFilterSection(
                selectedKind = draft.kindFilter,
                onSelect = { kind ->
                    draft = draft.copy(kindFilter = if (draft.kindFilter == kind) null else kind)
                },
            )
            if (availableTags.isNotEmpty()) {
                TagFilterSection(
                    tags = availableTags,
                    selectedTags = draft.selectedTags,
                    onToggle = { tag ->
                        val next = if (tag in draft.selectedTags) {
                            draft.selectedTags - tag
                        } else {
                            draft.selectedTags + tag
                        }
                        draft = draft.copy(selectedTags = next)
                    },
                )
            }
            RavenDivider()
            FilterActionRow(
                onClear = onClear,
                onApply = { onApply(draft) },
            )
        }
    }
}

@Composable
private fun SortChipSection(
    sorts: List<BrowseSortOption>,
    selectedKey: String,
    onSelect: (String) -> Unit,
) {
    val colors = LocalRavenColors.current
    Column(verticalArrangement = Arrangement.spacedBy(RavenSpacing.Inline)) {
        Text("排序", style = MaterialTheme.typography.titleSmall, color = colors.inkPrimary)
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(RavenSpacing.Inline),
        ) {
            sorts.forEach { option ->
                RavenFilterChip(
                    label = option.label,
                    selected = option.key == selectedKey,
                    onClick = { onSelect(option.key) },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun KindFilterSection(
    selectedKind: BrowseMediaKind?,
    onSelect: (BrowseMediaKind) -> Unit,
) {
    val colors = LocalRavenColors.current
    Column(verticalArrangement = Arrangement.spacedBy(RavenSpacing.Inline)) {
        Text("类型", style = MaterialTheme.typography.titleSmall, color = colors.inkPrimary)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(RavenSpacing.Inline),
            verticalArrangement = Arrangement.spacedBy(RavenSpacing.Tight),
        ) {
            BrowseMediaKind.entries.forEach { kind ->
                RavenFilterChip(
                    label = kind.label,
                    selected = selectedKind == kind,
                    onClick = { onSelect(kind) },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TagFilterSection(
    tags: List<String>,
    selectedTags: Set<String>,
    onToggle: (String) -> Unit,
) {
    val colors = LocalRavenColors.current
    Column(verticalArrangement = Arrangement.spacedBy(RavenSpacing.Inline)) {
        Text("标签", style = MaterialTheme.typography.titleSmall, color = colors.inkPrimary)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(RavenSpacing.Inline),
            verticalArrangement = Arrangement.spacedBy(RavenSpacing.Tight),
        ) {
            tags.forEach { tag ->
                RavenFilterChip(
                    label = tag,
                    selected = tag in selectedTags,
                    onClick = { onToggle(tag) },
                )
            }
        }
    }
}

@Composable
private fun FilterActionRow(
    onClear: () -> Unit,
    onApply: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = RavenSpacing.Tight),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RavenTextButton(text = "重置", onClick = onClear)
        RavenPrimaryButton(text = "应用筛选", onClick = onApply)
    }
}
