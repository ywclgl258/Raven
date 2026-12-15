package com.raven.app.feature.browse

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.model.SavedSearch

@Composable
internal fun SavedSearchSection(searches: List<SavedSearch>, actions: SavedSearchActions) {
    SearchShortcutSection(stringResource(R.string.browse_search_saved), searches) { saved ->
        val label = if (saved.siteIds.size <= 1) {
            listOfNotNull(saved.name, saved.filters.pageSummary(saved.language)).joinToString(" · ")
        } else {
            stringResource(R.string.browse_search_saved_sites, saved.name, saved.siteIds.size)
        }
        SearchShortcutRow(
            label, RavenIcons.Outlined.BookmarkAdded, "saved_search_chip_${saved.id}", "saved_search_delete_${saved.id}",
            onSelect = { actions.onApplySavedSearch(saved) },
            onDelete = { actions.onDeleteSavedSearch(saved.id) },
        )
    }
}
