package com.raven.app.core.database.repository

import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.database.dao.SmartShelfDao
import com.raven.app.core.database.dao.isSmartShelfVisibleForHiddenSites
import com.raven.app.core.database.mapper.sanitized
import com.raven.app.core.database.mapper.toDomain
import com.raven.app.core.database.mapper.toEntity
import com.raven.app.core.database.withLibraryVisibility
import com.raven.app.core.model.SmartShelf
import java.util.UUID
import kotlinx.coroutines.flow.Flow

/**
 * Smart shelf storage and visibility logic extracted from [ShelfRepository].
 */
internal class SmartShelfStore(
    private val smartShelfDao: SmartShelfDao,
    private val privateLibrary: PrivateLibraryAccess?,
    private val clock: () -> Long,
) {
    fun observeSmartShelves(): Flow<List<SmartShelf>> =
        smartShelfDao.observeAll().withLibraryVisibility(privateLibrary) { rows, policy ->
            rows.mapNotNull { row ->
                row.toDomain().takeIf { shelf -> isSmartShelfVisible(shelf, policy) }
            }
        }

    fun observeSmartShelf(id: String): Flow<SmartShelf?> =
        smartShelfDao.observeById(id).withLibraryVisibility(privateLibrary) { row, policy ->
            row?.toDomain()?.takeIf { shelf -> isSmartShelfVisible(shelf, policy) }
        }

    internal fun isSmartShelfVisible(
        shelf: SmartShelf,
        policy: PrivateLibraryVisibility?,
    ): Boolean {
        if (policy == null) return true
        if (policy.restoring) return false
        if (policy.revealPrivate) return true
        return isSmartShelfVisibleForHiddenSites(shelf, policy.hiddenSiteIds)
    }

    suspend fun saveSmartShelf(smartShelf: SmartShelf): SmartShelf {
        val cleanName = smartShelf.name.trim()
        require(cleanName.length in 1..ShelfRepository.MAX_SHELF_NAME_LENGTH) {
            "SmartShelf name must be 1..${ShelfRepository.MAX_SHELF_NAME_LENGTH} characters"
        }
        val prepared = smartShelf.copy(
            id = smartShelf.id.trim().ifBlank { UUID.randomUUID().toString() },
            name = cleanName,
            createdAt = smartShelf.createdAt.takeIf { it > 0L } ?: clock(),
            filterSpec = smartShelf.filterSpec.sanitized(),
        )
        smartShelfDao.upsert(prepared.toEntity())
        return prepared
    }

    suspend fun deleteSmartShelf(id: String) {
        smartShelfDao.deleteById(id)
    }
}
