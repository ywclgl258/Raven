package com.raven.app.core.database.dao

/** The row ID orders records and distinguishes entries for the same work. */
data class LibrarySearchRow(
    val rowId: Long,
    val source: String,
    val siteId: String,
    val targetId: String,
    val mediaId: String,
    val kind: String,
    val title: String,
    val subtitle: String,
    val url: String = "",
    val pageNumber: Int = 0,
    val positionMs: Long = -1,
)

data class LibrarySearchCandidate(
    val hit: LibrarySearchRow,
    val shelfSite: String?,
    val shelfFilter: String?,
)

interface LibraryFtsDao {
    suspend fun search(
        query: String,
        limit: Int = 50,
        hiddenSites: List<String> = emptyList(),
        revealPrivate: Boolean = false,
    ): List<LibrarySearchRow>
}
