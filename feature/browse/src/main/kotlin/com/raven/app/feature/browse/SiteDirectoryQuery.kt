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
): SiteDirectoryUiState {
    val needle = query.trim().lowercase()
    val mapped = rawEntries.map { it.toDisplayEntry(dictionary, translateTags) }
    val entries = if (needle.isEmpty()) mapped else mapped.filter { it.matchesDirectoryQuery(needle) }
    return SiteDirectoryUiState(
        site = site,
        activeSection = activeSection,
        sections = sections,
        filterQuery = query,
        entries = entries,
        totalLoadedCount = rawEntries.size,
        isLoading = isLoading,
        isRefreshing = isRefreshing,
        isLoadingMore = isLoadingMore,
        // Paging is only meaningful for the unfiltered remote dataset. Any local filter text,
        // or a loaded remote query, hides the footer so scrolling to the end can never request page 2 with a
        // query that does not match the page-1 request that produced these entries.
        hasMore = hasMore && loadedQuery == null && needle.isEmpty(),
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
