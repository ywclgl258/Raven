package com.raven.app.core.database.repository

import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.dao.FavoriteFolderDao
import com.raven.app.core.database.entity.FavoriteFolderEntity
import com.raven.app.core.database.entity.FavoriteFolderItemEntity
import com.raven.app.core.model.FavoriteItem
import java.util.UUID
import kotlinx.coroutines.flow.Flow

/** A favorites folder plus the membership keys it holds. */
data class FavoriteFolderFold(
    val id: String,
    val name: String,
    val position: Int,
    val memberKeys: Set<String>,
)

/**
 * User-defined favorites folders (many-to-many with favorites). Folders persist when empty and are
 * ordered by `position`. Deleting a folder only drops memberships, never the favorites themselves.
 */
class FavoriteFolderRepository(
    private val dao: FavoriteFolderDao,
    private val transactionRunner: DatabaseTransactionRunner,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    fun observeFolders(): Flow<List<FavoriteFolderEntity>> = dao.observeFolders()

    fun observeMemberships(): Flow<List<FavoriteFolderItemEntity>> = dao.observeAllMemberships()

    suspend fun create(name: String): FavoriteFolderEntity {
        val trimmed = name.trim()
        require(trimmed.isNotEmpty()) { "Folder name must not be blank" }
        val now = clock()
        val position = (dao.getFolders().maxOfOrNull { it.position } ?: -1) + 1
        val entity = FavoriteFolderEntity(
            id = UUID.randomUUID().toString(),
            name = trimmed,
            position = position,
            createdAt = now,
            updatedAt = now,
        )
        dao.upsertFolder(entity)
        return entity
    }

    suspend fun rename(id: String, name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        dao.rename(id, trimmed, clock())
    }

    suspend fun delete(id: String) = dao.deleteFolder(id)

    /** Persists the given ordered folder ids as their new positions. */
    suspend fun reorder(orderedIds: List<String>): Unit = transactionRunner {
        val now = clock()
        orderedIds.forEachIndexed { index, id -> dao.updatePosition(id, index, now) }
    }

    suspend fun assign(folderId: String, items: List<FavoriteItem>): Int {
        if (items.isEmpty()) return 0
        val now = clock()
        val rows = items.map { item ->
            FavoriteFolderItemEntity(
                folderId = folderId,
                siteId = item.siteId.value,
                kind = item.kind,
                targetId = item.targetId,
                addedAt = now,
            )
        }
        return dao.insertMemberships(rows).count { it != -1L }
    }

    suspend fun removeMembers(folderId: String, items: List<FavoriteItem>) = transactionRunner {
        items.forEach { dao.removeMembership(folderId, it.siteId.value, it.kind, it.targetId) }
    }

    /** Replaces this item's folder set with [folderIds] (adds missing, removes absent). */
    suspend fun setFoldersForItem(item: FavoriteItem, folderIds: Set<String>): Unit = transactionRunner {
        val current = dao.membershipsForItem(item.siteId.value, item.kind, item.targetId)
        current.filter { it.folderId !in folderIds }
            .forEach { dao.removeMembership(it.folderId, it.siteId, it.kind, it.targetId) }
        val now = clock()
        val rows = folderIds.map { folderId ->
            FavoriteFolderItemEntity(folderId, item.siteId.value, item.kind, item.targetId, now)
        }
        if (rows.isNotEmpty()) dao.insertMemberships(rows)
    }

    suspend fun removeItemFromAllFolders(item: FavoriteItem) {
        dao.removeFromAllFolders(item.siteId.value, item.kind, item.targetId)
    }
}
