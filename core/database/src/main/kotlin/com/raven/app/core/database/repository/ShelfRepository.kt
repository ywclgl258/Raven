package com.raven.app.core.database.repository

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.DefaultAppDispatchers
import com.raven.app.core.database.Change
import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.database.DEFAULT_WATCH_LATER_NAME
import com.raven.app.core.database.Select
import com.raven.app.core.database.entity.ShelfEntity
import com.raven.app.core.database.mapper.toDomain
import com.raven.app.core.database.model.ShelfWithSummary
import com.raven.app.core.database.model.SmartShelfEntry
import com.raven.app.core.database.model.SmartShelfOverview
import com.raven.app.core.database.read
import com.raven.app.core.database.withLibraryVisibility
import com.raven.app.core.database.write
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.ShelfItem
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SmartShelf
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart

/**
 * Manages built-in `"watch-later"` shelf, custom shelves (notes, pinning, custom cover, manual reorder,
 * completion tracking), and [SmartShelf] CRUD + live dynamic rule evaluation.
 */
class ShelfRepository(
    private val daos: ShelfDaos,
    private val transactionRunner: DatabaseTransactionRunner,
    private val clock: () -> Long = System::currentTimeMillis,
    private val mediaTagCacheRepository: MediaTagCacheRepository? = null,
    private val privateLibrary: PrivateLibraryAccess? = null,
    private val dispatchers: AppDispatchers = DefaultAppDispatchers(),
    private val catalogRuntime: SmartShelfCatalogRuntime = SmartShelfCatalogRuntime(),
) {
    private val crud = ShelfCrudOperations(
        shelfDao = daos.shelfDao,
        shelfItemDao = daos.shelfItemDao,
        transactionRunner = transactionRunner,
        clock = clock,
        privateLibrary = privateLibrary,
        ensureWatchLater = { ensureWatchLaterShelf() },
        nextModifiedAt = ::nextModifiedAt,
    )
    private val itemOps = ShelfItemOperations(
        shelfDao = daos.shelfDao,
        shelfItemDao = daos.shelfItemDao,
        transactionRunner = transactionRunner,
        clock = clock,
        ensureWatchLater = { ensureWatchLaterShelf() },
        nextModifiedAt = ::nextModifiedAt,
    )
    private val smartShelves = SmartShelfStore(daos.smartShelfDao, privateLibrary, clock, transactionRunner)
    private val catalog = ShelfCatalogFlow(
        transactionRunner = transactionRunner,
        daos = daos,
        mediaTagCacheRepository = mediaTagCacheRepository,
        privateLibrary = privateLibrary,
        dispatchers = dispatchers,
        catalogRuntime = catalogRuntime,
        smartShelves = smartShelves,
        clock = clock,
    )
    private val summary = ShelfSummaryFlow(
        transactionRunner = transactionRunner,
        observeShelves = { observeShelves() },
        shelfItemDao = daos.shelfItemDao,
        privateLibrary = privateLibrary,
    )

    // ---- Built-in Watch Later guarantee ----

    suspend fun ensureWatchLaterShelf(
        defaultName: String = DEFAULT_WATCH_LATER_NAME,
    ): Shelf {
        val now = clock()
        val entity = ShelfEntity(
            id = Shelf.WATCH_LATER_ID,
            name = defaultName,
            note = "",
            isPinned = false,
            isSystem = true,
            coverCompositeKey = null,
            createdAt = now,
            modifiedAt = now,
        )
        transactionRunner.write(Change.EnsureShelf, *entity.arguments()) ?: checkNotNull(daos.shelfDao).insertIgnore(entity)
        return requireNotNull(transactionRunner.read(Select.Shelf, entity.id, native = { shelf(it) }) {
            checkNotNull(daos.shelfDao).getById(entity.id)
        }).toDomain()
    }

    // ---- Custom & System Shelves ----

    fun observeShelves(): Flow<List<Shelf>> =
        transactionRunner.read(Select.Shelves, native = { shelves(it) }) {
            checkNotNull(daos.shelfDao).observeAll()
        }
            .onStart { ensureWatchLaterShelf() }
            .withLibraryVisibility(privateLibrary) { rows, policy ->
                rows.filter {
                    policy?.allowsShelf(it.id) != false && (!it.isHidden || policy?.revealPrivate != false)
                }.map { it.toDomain() }
            }

    fun observeShelvesWithSummary(): Flow<List<ShelfWithSummary>> =
        summary.observeShelvesWithSummary()

    fun observeShelf(shelfId: String): Flow<Shelf?> =
        transactionRunner.read(Select.Shelf, shelfId, native = { observeShelf(it) }) {
            checkNotNull(daos.shelfDao).observeById(shelfId)
        }
            .onStart {
                if (shelfId == Shelf.WATCH_LATER_ID) ensureWatchLaterShelf()
            }
            .withLibraryVisibility(privateLibrary) { row, policy ->
                row?.takeIf {
                    policy?.allowsShelf(shelfId) != false && (!it.isHidden || policy?.revealPrivate != false)
                }?.toDomain()
            }

    fun observeShelfItems(shelfId: String): Flow<List<ShelfItem>> =
        transactionRunner.read(Select.ShelfItems, shelfId, native = { observeItems(it) }) {
            checkNotNull(daos.shelfItemDao).observeByShelf(shelfId)
        }.withLibraryVisibility(privateLibrary) { rows, policy ->
            if (policy?.allowsShelf(shelfId) == false) emptyList() else {
                rows.map { it.toDomain() }.filter { policy?.allowsMedia(it.siteId, it.mediaId) != false }
            }
        }

    fun observeShelfItemKeys(shelfId: String): Flow<Set<String>> =
        observeShelfItems(shelfId).map { items -> items.mapTo(linkedSetOf()) { it.compositeKey } }

    fun observeContainingShelfIds(siteId: SiteId, mediaId: String): Flow<List<String>> =
        transactionRunner.read(Select.ContainingShelves, siteId.value, mediaId, native = { containingShelves(it) }) {
            checkNotNull(daos.shelfItemDao).observeContainingShelfIds(siteId.value, mediaId)
        }
            .withLibraryVisibility(privateLibrary) { ids, policy ->
                if (policy?.allowsMedia(siteId, mediaId) == false) emptyList() else {
                    ids.filter { policy?.allowsShelf(it) != false }
                }
            }

    suspend fun setShelfHidden(shelfId: String, hidden: Boolean) = crud.setShelfHidden(shelfId, hidden)

    suspend fun createShelf(
        name: String,
        note: String = "",
        isPinned: Boolean = false,
        id: String = UUID.randomUUID().toString(),
    ): Shelf = crud.createShelf(name, note, isPinned, id)

    suspend fun updateShelf(
        shelfId: String,
        name: String? = null,
        note: String? = null,
        isPinned: Boolean? = null,
        coverCompositeKey: String? = null,
        clearCover: Boolean = false,
    ): Shelf = crud.updateShelf(shelfId, name, note, isPinned, coverCompositeKey, clearCover)

    suspend fun deleteShelf(shelfId: String) = crud.deleteShelf(shelfId)

    suspend fun addItem(shelfId: String, item: ShelfItem): Boolean = itemOps.addItem(shelfId, item)

    suspend fun addItems(shelfId: String, items: List<ShelfItem>): Int = itemOps.addItems(shelfId, items)

    suspend fun toggleItem(shelfId: String, item: ShelfItem): Boolean = itemOps.toggleItem(shelfId, item)

    suspend fun removeItem(shelfId: String, siteId: SiteId, mediaId: String) =
        itemOps.removeItem(shelfId, siteId, mediaId)

    suspend fun setItemCompleted(
        shelfId: String,
        siteId: SiteId,
        mediaId: String,
        completed: Boolean,
    ) = itemOps.setItemCompleted(shelfId, siteId, mediaId, completed)

    suspend fun moveItem(
        shelfId: String,
        siteId: SiteId,
        mediaId: String,
        delta: Int,
    ): Boolean = itemOps.moveItem(shelfId, siteId, mediaId, delta)

    suspend fun reorderItems(
        shelfId: String,
        orderedKeys: List<Pair<SiteId, String>>,
    ) = itemOps.reorderItems(shelfId, orderedKeys)

    // ---- Smart Shelves CRUD & Live Evaluator ----

    fun observeSmartShelves(): Flow<List<SmartShelf>> = smartShelves.observeSmartShelves()

    fun observeSmartShelf(id: String): Flow<SmartShelf?> = smartShelves.observeSmartShelf(id)

    suspend fun saveSmartShelf(smartShelf: SmartShelf): SmartShelf = smartShelves.saveSmartShelf(smartShelf)

    suspend fun deleteSmartShelf(id: String) = smartShelves.deleteSmartShelf(id)

    fun observeSmartShelfOverviews(
        policy: PrivateLibraryVisibility? = null,
        nowProvider: () -> Long = clock,
    ): Flow<List<SmartShelfOverview>> = catalog.observeSmartShelfOverviews(policy, nowProvider)

    fun observeCatalog(): Flow<List<SmartShelfEntry>> = catalog.observeCatalog()

    fun observeSmartShelfEntries(
        smartShelf: SmartShelf,
        nowProvider: () -> Long = clock,
    ): Flow<List<SmartShelfEntry>> = catalog.observeSmartShelfEntries(smartShelf, nowProvider)

    fun observeSmartShelfMatchCount(smartShelf: SmartShelf): Flow<Int> =
        catalog.observeSmartShelfMatchCount(smartShelf)

    fun observeSmartShelfEntries(
        smartShelfId: String,
        nowProvider: () -> Long = clock,
    ): Flow<List<SmartShelfEntry>> = catalog.observeSmartShelfEntries(smartShelfId, nowProvider)

    private fun nextModifiedAt(previous: Long): Long =
        maxOf(clock(), previous.coerceAtMost(Long.MAX_VALUE - 1L) + 1L)

    companion object {
        const val MAX_SHELF_NAME_LENGTH: Int = 80
        const val MAX_SHELF_NOTE_LENGTH: Int = 1_000
        const val DEFAULT_CATALOG_DEBOUNCE_MS: Long = 150L
    }
}

internal fun ShelfEntity.arguments(): Array<Any?> = arrayOf(
    id, name, note, isPinned, isSystem, coverCompositeKey, createdAt, modifiedAt, isHidden,
)
