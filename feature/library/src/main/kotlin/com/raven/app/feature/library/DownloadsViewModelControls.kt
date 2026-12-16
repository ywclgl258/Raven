package com.raven.app.feature.library

import com.raven.app.core.model.SiteId
import kotlinx.coroutines.flow.update

/**
 * Pure filter/selection mutators split out of [DownloadsViewModel] to keep that file inside the
 * 250-line budget. They only touch the internal controls flow and the public UI state, so no
 * action or repository work is duplicated here.
 */

internal fun DownloadsViewModel.updateSearchQuery(query: String) {
    controls.update { it.copy(searchQuery = query) }
}

internal fun DownloadsViewModel.toggleFiltersExpanded() {
    controls.update { it.copy(filtersExpanded = !it.filtersExpanded) }
}

internal fun DownloadsViewModel.selectKindFilter(filter: DownloadKindFilter) {
    controls.update { it.copy(kindFilter = filter) }
}

internal fun DownloadsViewModel.selectSiteFilter(siteId: SiteId?) {
    controls.update { it.copy(siteFilter = siteId) }
}

internal fun DownloadsViewModel.selectGroupFilter(group: String?) {
    controls.update { it.copy(groupFilter = group?.trim()?.takeIf(String::isNotEmpty)) }
}

internal fun DownloadsViewModel.toggleTag(tagKey: String) {
    controls.update {
        val selected = if (tagKey in it.selectedTagKeys) it.selectedTagKeys - tagKey else it.selectedTagKeys + tagKey
        it.copy(selectedTagKeys = selected)
    }
}

internal fun DownloadsViewModel.selectTagNamespace(namespace: String?) {
    controls.update { it.copy(selectedTagNamespace = namespace) }
}

internal fun DownloadsViewModel.clearTagFilters() {
    controls.update { it.copy(selectedTagKeys = emptySet(), selectedTagNamespace = null) }
}

internal fun DownloadsViewModel.toggleSection(sectionKey: String) {
    controls.update {
        val collapsed = if (sectionKey in it.collapsedSectionKeys) {
            it.collapsedSectionKeys - sectionKey
        } else {
            it.collapsedSectionKeys + sectionKey
        }
        it.copy(collapsedSectionKeys = collapsed)
    }
}

internal fun DownloadsViewModel.resetExtraFilters() {
    controls.update {
        it.copy(
            kindFilter = DownloadKindFilter.ALL,
            siteFilter = null,
            groupFilter = null,
            selectedTagKeys = emptySet(),
            selectedTagNamespace = null,
            searchQuery = "",
        )
    }
}

internal fun DownloadsViewModel.toggleSelectionMode(enabled: Boolean = !controls.value.selectionMode) {
    controls.update {
        it.copy(selectionMode = enabled, selectedIds = if (enabled) it.selectedIds else emptySet())
    }
}

internal fun DownloadsViewModel.enterSelection(id: String) {
    controls.update { it.copy(selectionMode = true, selectedIds = it.selectedIds + id) }
}

internal fun DownloadsViewModel.toggleSelection(id: String) {
    controls.update { current ->
        val next = if (id in current.selectedIds) current.selectedIds - id else current.selectedIds + id
        current.copy(selectionMode = next.isNotEmpty() || current.selectionMode, selectedIds = next)
    }
}

internal fun DownloadsViewModel.selectRange(ids: Collection<String>) {
    if (ids.isEmpty()) return
    controls.update { it.copy(selectionMode = true, selectedIds = it.selectedIds + ids) }
}

internal fun DownloadsViewModel.selectAllVisible() {
    val allVisible = uiState.value.items.map { it.id }.toSet()
    if (allVisible.isEmpty()) return
    controls.update { it.copy(selectionMode = true, selectedIds = allVisible) }
}

internal fun DownloadsViewModel.clearSelection() {
    controls.update { it.copy(selectionMode = false, selectedIds = emptySet()) }
}

internal fun DownloadsViewModel.dismissBatchErrors() {
    val signature = batchErrorSignature(uiState.value.batchProgress)
    controls.update { it.copy(dismissedBatchSignature = signature) }
}
