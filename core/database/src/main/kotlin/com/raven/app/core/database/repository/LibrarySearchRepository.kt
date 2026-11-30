package com.raven.app.core.database.repository

import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.dao.LibraryFtsDao
import com.raven.app.core.database.dao.LibrarySearchHit
import com.raven.app.core.database.dao.SmartShelfDao
import com.raven.app.core.database.dao.isSmartShelfVisibleForHiddenSites
import com.raven.app.core.database.mapper.toDomain

/**
 * Privacy-enforcing wrapper around [LibraryFtsDao] that double-checks multi-site
 * `smart_shelves.filter_json` rules against [PrivateLibraryAccess].
 */
class LibrarySearchRepository(
    private val libraryFtsDao: LibraryFtsDao,
    private val smartShelfDao: SmartShelfDao,
    private val privateLibrary: PrivateLibraryAccess? = null,
) {
    suspend fun search(
        query: String,
        limit: Int = 50,
        includeUnlocked: Boolean = true,
    ): List<LibrarySearchHit> {
        val policy = privateLibrary?.current(includeUnlocked)
        if (policy?.restoring == true) return emptyList()
        val hiddenSiteValues = policy?.hiddenSiteIds?.map { it.value }.orEmpty()
        val revealPrivate = policy?.revealPrivate ?: true
        val rawHits = libraryFtsDao.search(
            query = query,
            limit = limit,
            hiddenSites = hiddenSiteValues,
            revealPrivate = revealPrivate,
        )
        if (policy == null || revealPrivate || policy.hiddenSiteIds.isEmpty()) return rawHits
        val smartHits = rawHits.filter { it.source == "smart_shelves" }
        if (smartHits.isEmpty()) return rawHits
        val visibleSmartIds = smartShelfDao.getAll()
            .asSequence()
            .map { it.toDomain() }
            .filter { isSmartShelfVisibleForHiddenSites(it, policy.hiddenSiteIds) }
            .mapTo(hashSetOf()) { it.id }
        return rawHits.filter { hit ->
            hit.source != "smart_shelves" || hit.targetId in visibleSmartIds
        }
    }
}
