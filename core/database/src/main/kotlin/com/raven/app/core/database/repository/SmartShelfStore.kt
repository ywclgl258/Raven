package com.raven.app.core.database.repository

import com.raven.app.core.database.Change
import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.database.Select
import com.raven.app.core.database.dao.SmartShelfDao
import com.raven.app.core.database.entity.SmartShelfEntity
import com.raven.app.core.database.mapper.sanitized
import com.raven.app.core.database.mapper.toDomain
import com.raven.app.core.database.mapper.toEntity
import com.raven.app.core.database.read
import com.raven.app.core.database.visibleSmartShelves
import com.raven.app.core.database.withLibraryVisibility
import com.raven.app.core.database.write
import com.raven.app.core.model.SmartShelf
import java.util.UUID
import kotlinx.coroutines.flow.Flow

/**
 * Smart shelf storage and visibility logic extracted from [ShelfRepository].
 */
internal class SmartShelfStore(
    private val smartShelfDao: SmartShelfDao? = null,
    private val privateLibrary: PrivateLibraryAccess?,
    private val clock: () -> Long,
    private val transactionRunner: DatabaseTransactionRunner,
) {
    fun observeSmartShelves(): Flow<List<SmartShelf>> =
        transactionRunner.read(Select.SmartShelves, native = { smartShelves(it) }) {
            checkNotNull(smartShelfDao).observeAll()
        }.withLibraryVisibility(privateLibrary) { rows, policy ->
            rows.visibleRows(policy).map { it.toDomain() }
        }

    fun observeSmartShelf(id: String): Flow<SmartShelf?> =
        transactionRunner.read(Select.SmartShelf, id, native = { observeSmartShelf(it) }) {
            checkNotNull(smartShelfDao).observeById(id)
        }.withLibraryVisibility(privateLibrary) { row, policy ->
            listOfNotNull(row).visibleRows(policy).singleOrNull()?.toDomain()
        }

    private fun List<SmartShelfEntity>.visibleRows(policy: PrivateLibraryVisibility?): List<SmartShelfEntity> =
        when {
            policy == null -> this
            policy.restoring -> emptyList()
            policy.revealPrivate -> this
            else -> visibleSmartShelves(policy.hiddenSiteIds)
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
        val row = prepared.toEntity()
        transactionRunner.write(
            Change.SaveSmart, row.id, row.name, row.rule.name, row.mediaKindFilter?.name, row.siteIdFilter,
            row.isPinned, row.createdAt, row.filterJson,
        ) ?: checkNotNull(smartShelfDao).upsert(row)
        return prepared
    }

    suspend fun deleteSmartShelf(id: String) {
        transactionRunner.write(Change.DeleteSmart, id) ?: checkNotNull(smartShelfDao).deleteById(id)
    }
}
