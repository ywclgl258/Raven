package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenSectionHeader
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.SearchHistoryEntry
import com.raven.app.core.model.SearchScope

private const val ShortcutPreviewCount = 3

@Composable
internal fun SearchHistorySection(history: List<SearchHistoryEntry>, saved: SavedSearchActions) {
    SearchShortcutSection(
        title = stringResource(R.string.browse_search_history),
        entries = history,
        onClear = saved.onClearHistory,
    ) { entry ->
        val siteKey = if (entry.siteId.isGlobal) "global" else entry.siteId.value
        val key = "${siteKey}_${entry.scope.name.lowercase()}_${entry.query}"
        val label = if (entry.scope == SearchScope.ALL) entry.query else {
            stringResource(R.string.browse_search_scoped_term, entry.scope.displayLabel(), entry.query)
        }
        SearchShortcutRow(
            label, RavenIcons.Outlined.History, "search_history_chip_$key", "search_history_delete_$key",
            onSelect = { saved.onSelectHistory(entry) },
            onDelete = { saved.onRemoveHistory(entry) },
        )
    }
}

@Composable
internal fun <T> SearchShortcutSection(
    title: String,
    entries: List<T>,
    onClear: (() -> Unit)? = null,
    row: @Composable (T) -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column {
        RavenSectionHeader(
            title = title,
            actionLabel = stringResource(R.string.browse_search_clear),
            showActionChevron = false,
            onActionClick = onClear,
        )
        RavenGroupedSection(Modifier.padding(horizontal = 16.dp)) {
            val visible = if (expanded) entries else entries.take(ShortcutPreviewCount)
            visible.forEachIndexed { index, entry ->
                if (index > 0) RavenGroupedDivider(insetWithIcon = true)
                row(entry)
            }
            if (entries.size > ShortcutPreviewCount) {
                RavenGroupedDivider()
                RavenGroupedRow(
                    title = if (expanded) stringResource(R.string.browse_search_less)
                        else stringResource(R.string.browse_search_more, entries.size),
                    onClick = { expanded = !expanded },
                )
            }
        }
    }
}

@Composable
internal fun SearchShortcutRow(
    label: String,
    icon: ImageVector,
    rowTag: String,
    deleteTag: String,
    onSelect: () -> Unit,
    onDelete: () -> Unit,
) {
    RavenGroupedRow(
        title = label,
        icon = icon,
        onClick = onSelect,
        modifier = Modifier.testTag(rowTag),
        trailingContent = {
            RavenIconButton(
                icon = RavenIcons.Outlined.Close,
                iconSize = 16.dp,
                contentDescription = stringResource(R.string.browse_search_remove, label),
                tint = LocalRavenColors.current.inkTertiary,
                onClick = onDelete,
                modifier = Modifier.testTag(deleteTag),
            )
        },
    )
}
