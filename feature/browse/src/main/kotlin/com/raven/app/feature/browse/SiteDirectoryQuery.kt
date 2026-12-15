package com.raven.app.feature.browse

import com.raven.app.core.common.TagDictionary
import com.raven.app.core.model.DirectoryEntry
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteSectionSpec

internal data class DirectoryLoadState(
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isLoadingMore: Boolean = false,
    val authGateRequired: Boolean = false,
    val errorMessage: String? = null,
    val paginationErrorMessage: String? = null,
    val rawEntries: List<DirectoryEntry> = emptyList(),
    val currentPage: Int = 1,
    val hasMore: Boolean = false,
    /** Remote query that produced [rawEntries]; paging must reuse it verbatim. */
    val loadedQuery: String? = null,
)

internal fun DirectoryLoadState.toDirectoryUiState(
    site: SiteDescriptor?,
    activeSection: String,
    sections: List<SiteSectionSpec>,
    query: String,
    dictionary: TagDictionary,
    translateTags: Boolean,
    loadedOnly: Boolean = false,
    parentTitle: String? = null,
): SiteDirectoryUiState {
    val currentQuery = query.trim().takeIf { it.isNotEmpty() }
    val matchesLoadedQuery = currentQuery == loadedQuery
    val mapped = rawEntries.map { it.toDisplayEntry(dictionary, translateTags) }
    val entries = if (currentQuery == null || matchesLoadedQuery) mapped else {
        val needle = currentQuery.lowercase()
        mapped.filter { it.matchesDirectoryQuery(needle) }
    }
    return SiteDirectoryUiState(
        site = site,
        activeSection = activeSection,
        parentTitle = parentTitle?.takeIf(String::isNotBlank),
        sections = sections,
        filterQuery = query,
        entries = entries,
        totalLoadedCount = rawEntries.size,
        loadedOnly = loadedOnly,
        isLoading = isLoading,
        isRefreshing = isRefreshing,
        isLoadingMore = isLoadingMore,
        hasMore = hasMore && matchesLoadedQuery,
        authGateRequired = authGateRequired,
        errorMessage = errorMessage,
        paginationErrorMessage = paginationErrorMessage,
    )
}

private fun DirectoryDisplayEntry.matchesDirectoryQuery(needle: String): Boolean =
    displayTitle.lowercase().contains(needle) ||
        entry.title.lowercase().contains(needle) ||
        entry.id.lowercase().contains(needle) ||
        secondaryCaption?.lowercase()?.contains(needle) == true

private fun DirectoryEntry.toDisplayEntry(dictionary: TagDictionary, translateTags: Boolean): DirectoryDisplayEntry {
    val translated = if (translateTags && (kind == SearchScope.TAG || kind == SearchScope.ALL)) {
        dictionary.translate(id) ?: dictionary.translate(title)
    } else {
        null
    }
    val displayTitle = translated?.takeIf { !it.equals(title, ignoreCase = true) } ?: title
    val caption = buildList {
        if (translated != null && !translated.equals(title, ignoreCase = true)) {
            add(title)
        }
        if (subtitle.isNotBlank()) add(subtitle)
    }.joinToString(" · ").ifBlank { null }

    return DirectoryDisplayEntry(
        entry = this,
        displayTitle = displayTitle,
        secondaryCaption = caption,
    )
}
