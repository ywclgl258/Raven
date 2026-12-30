package com.raven.app.feature.browse

import com.raven.app.core.common.RustParsers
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

private class ProjectedDirectory(
    val hasMore: Boolean,
    val entries: List<DirectoryDisplayEntry>,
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
    val translations = rawEntries.map { entry ->
        if (translateTags && (entry.kind == SearchScope.TAG || entry.kind == SearchScope.ALL)) {
            dictionary.translate(entry.id) ?: dictionary.translate(entry.title)
        } else {
            null
        }
    }
    val projected = checkNotNull(
        RustParsers.request(877, {
            text("SITE_DIR_PROJECT")
            text(query)
            flag(loadedQuery != null)
            text(loadedQuery.orEmpty())
            flag(hasMore)
            int(rawEntries.size)
            rawEntries.forEachIndexed { idx, entry ->
                text(entry.id)
                text(entry.title)
                text(entry.subtitle)
                val translated = translations[idx]
                flag(translated != null)
                text(translated.orEmpty())
            }
        }) {
            val outHasMore = flag()
            val n = count(Int.SIZE_BYTES * 3)
            val entries = List(n) {
                val origIdx = int()
                require(origIdx in rawEntries.indices)
                val displayTitle = text()
                val caption = if (flag()) text() else null
                DirectoryDisplayEntry(
                    entry = rawEntries[origIdx],
                    displayTitle = displayTitle,
                    secondaryCaption = caption,
                )
            }
            ProjectedDirectory(outHasMore, entries)
        },
    ) { "Rust site directory projection (op 877) unavailable" }
    return SiteDirectoryUiState(
        site = site,
        activeSection = activeSection,
        parentTitle = parentTitle?.takeIf(String::isNotBlank),
        sections = sections,
        filterQuery = query,
        entries = projected.entries,
        totalLoadedCount = rawEntries.size,
        loadedOnly = loadedOnly,
        isLoading = isLoading,
        isRefreshing = isRefreshing,
        isLoadingMore = isLoadingMore,
        hasMore = projected.hasMore,
        authGateRequired = authGateRequired,
        errorMessage = errorMessage,
        paginationErrorMessage = paginationErrorMessage,
    )
}
