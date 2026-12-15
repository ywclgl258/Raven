package com.raven.app.feature.browse

import com.raven.app.core.model.DirectoryEntry
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteSectionSpec

data class SiteDirectoryUiState(
    val site: SiteDescriptor? = null,
    val activeSection: String = "",
    val parentTitle: String? = null,
    val sections: List<SiteSectionSpec> = emptyList(),
    val filterQuery: String = "",
    val entries: List<DirectoryDisplayEntry> = emptyList(),
    val loadedOnly: Boolean = false,
    val totalLoadedCount: Int = 0,
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isLoadingMore: Boolean = false,
    val hasMore: Boolean = false,
    val authGateRequired: Boolean = false,
    val errorMessage: String? = null,
    val paginationErrorMessage: String? = null,
)

data class DirectoryDisplayEntry(
    val entry: DirectoryEntry,
    val displayTitle: String,
    val secondaryCaption: String?,
)
