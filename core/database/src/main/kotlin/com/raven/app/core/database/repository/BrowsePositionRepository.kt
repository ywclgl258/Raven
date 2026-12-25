package com.raven.app.core.database.repository

import com.raven.app.core.database.Change
import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.Select
import com.raven.app.core.database.dao.BrowsePositionDao
import com.raven.app.core.database.mapper.toDomain
import com.raven.app.core.database.mapper.toEntity
import com.raven.app.core.database.model.BrowsePosition
import com.raven.app.core.database.read
import com.raven.app.core.database.write
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Persists the last 32 scroll restoration anchors per site, including a separate default scope.
 */
class BrowsePositionRepository(
    private val browsePositionDao: BrowsePositionDao? = null,
    private val transactionRunner: DatabaseTransactionRunner,
    private val maxPositions: Int = BrowsePositionDao.MAX_BROWSE_POSITIONS,
    private val clock: () -> Long = System::currentTimeMillis,
    private val isIncognito: suspend (SiteId?) -> Boolean = { false },
) {
    fun observe(positionKey: String): Flow<BrowsePosition?> =
        transactionRunner.read(Select.Position, positionKey, native = { observePosition(it) }) {
            checkNotNull(browsePositionDao).observeByKey(positionKey)
        }.map { it?.toDomain() }

    fun observeAll(): Flow<List<BrowsePosition>> =
        transactionRunner.read(Select.Positions, native = { positions(it) }) {
            checkNotNull(browsePositionDao).observeAll()
        }.map { rows -> rows.map { it.toDomain() } }

    suspend fun get(positionKey: String): BrowsePosition? =
        transactionRunner.read(Select.Position, positionKey, native = { position(it) }) {
            checkNotNull(browsePositionDao).getByKey(positionKey)
        }?.toDomain()

    suspend fun save(position: BrowsePosition, bypassIncognito: Boolean = false) {
        require(position.positionKey.isNotBlank()) { "BrowsePosition.positionKey must not be blank" }
        require(position.workId.isNotBlank()) { "BrowsePosition.workId must not be blank" }
        if (!bypassIncognito && isIncognito(position.siteId)) return
        val entity = position.copy(
            updatedAt = position.updatedAt.takeIf { it > 0L } ?: clock(),
        ).toEntity()
        val written = transactionRunner.write(
            Change.SavePosition, entity.positionKey, entity.siteId, entity.workId, entity.throughPage,
            entity.shelfId, entity.updatedAt, maxPositions,
        )
        if (written == null) transactionRunner {
            checkNotNull(browsePositionDao).upsert(entity)
            checkNotNull(browsePositionDao).pruneBySite(entity.siteId, maxPositions)
        }
    }

    suspend fun remove(positionKey: String) {
        transactionRunner.write(Change.DeletePosition, positionKey) ?: checkNotNull(browsePositionDao).deleteByKey(positionKey)
    }

    suspend fun clearBySite(siteId: SiteId) {
        transactionRunner.write(Change.DeletePositionSite, siteId.value) ?: checkNotNull(browsePositionDao).deleteBySite(siteId.value)
    }

    suspend fun clearAll() {
        transactionRunner.write(Change.DeleteAllPositions) ?: checkNotNull(browsePositionDao).deleteAll()
    }
}
