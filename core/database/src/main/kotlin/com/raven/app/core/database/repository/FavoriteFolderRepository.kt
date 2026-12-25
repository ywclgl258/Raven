package com.raven.app.core.database.repository

import com.raven.app.core.database.Change
import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.Select
import com.raven.app.core.database.dao.FavoriteFolderDao
import com.raven.app.core.database.entity.FavoriteFolderEntity
import com.raven.app.core.database.entity.FavoriteFolderItemEntity
import com.raven.app.core.database.nativeRoom
import com.raven.app.core.database.read
import com.raven.app.core.database.write
import com.raven.app.core.database.writeBatch
import com.raven.app.core.model.FavoriteItem
import java.util.UUID
import kotlinx.coroutines.flow.Flow

/**
 * User-defined favorites folders (many-to-many with favorites). Folders persist when empty and are
 * ordered by `position`. Deleting a folder only drops memberships, never the favorites themselves.
 */
class FavoriteFolderRepository(
    private val dao: FavoriteFolderDao? = null,
    private val transactionRunner: DatabaseTransactionRunner,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    fun observeFolders(): Flow<List<FavoriteFolderEntity>> =
        transactionRunner.read(Select.Folders, native = { folders(it) }) { checkNotNull(dao).observeFolders() }

    fun observeMemberships(): Flow<List<FavoriteFolderItemEntity>> =
        transactionRunner.read(Select.AllMemberships, native = { memberships(it) }) { checkNotNull(dao).observeAllMemberships() }

    suspend fun create(name: String): FavoriteFolderEntity = transactionRunner {
        val trimmed = name.trim()
        require(trimmed.isNotEmpty()) { "Folder name must not be blank" }
        val now = clock()
        val position = transactionRunner.read(Select.NextFolderPosition, native = { nextFolderPosition(it) }) {
            (checkNotNull(dao).getFolders().maxOfOrNull { it.position } ?: -1) + 1
        }
        val entity = FavoriteFolderEntity(
            id = UUID.randomUUID().toString(),
            name = trimmed,
            position = position,
            createdAt = now,
            updatedAt = now,
        )
        transactionRunner.write(Change.AddFolder, entity.id, trimmed, position, now, now) ?: checkNotNull(dao).upsertFolder(entity)
        entity
    }

    suspend fun rename(id: String, name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        val now = clock()
        transactionRunner.write(Change.RenameFolder, trimmed, now, id) ?: checkNotNull(dao).rename(id, trimmed, now)
    }

    suspend fun delete(id: String) {
        transactionRunner.write(Change.DeleteFolder, id) ?: checkNotNull(dao).deleteFolder(id)
    }

    /** Persists the given ordered folder ids as their new positions. */
    suspend fun reorder(orderedIds: List<String>): Unit = transactionRunner {
        val now = clock()
        transactionRunner.nativeRoom?.writeBatch(
            Change.MoveFolder, orderedIds.mapIndexed { index, id -> arrayOf<Any?>(index, now, id) },
        ) ?: orderedIds.forEachIndexed { index, id -> checkNotNull(dao).updatePosition(id, index, now) }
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
        return addMemberships(rows)
    }

    private suspend fun addMemberships(rows: List<FavoriteFolderItemEntity>): Int =
        transactionRunner.nativeRoom?.writeBatch(
            Change.AddMembership,
            rows.map { arrayOf<Any?>(it.folderId, it.siteId, it.kind.name, it.targetId, it.addedAt) },
        ) ?: checkNotNull(dao).insertMemberships(rows).count { it != -1L }

    suspend fun removeMembers(folderId: String, items: List<FavoriteItem>): Unit = transactionRunner {
        transactionRunner.nativeRoom?.writeBatch(
            Change.DeleteMembership,
            items.map { arrayOf(folderId, it.siteId.value, it.kind.name, it.targetId) },
        ) ?: items.forEach { checkNotNull(dao).removeMembership(folderId, it.siteId.value, it.kind, it.targetId) }
    }

    /** Replaces this item's folder set with [folderIds] (adds missing, removes absent). */
    suspend fun setFoldersForItem(item: FavoriteItem, folderIds: Set<String>): Unit = transactionRunner {
        val current = transactionRunner.read(
            Select.MembershipsForItem, item.siteId.value, item.kind.name, item.targetId, native = { loadMemberships(it) },
        ) { checkNotNull(dao).membershipsForItem(item.siteId.value, item.kind, item.targetId) }
        val removed = current.filterNot { it.folderId in folderIds }
        transactionRunner.nativeRoom?.writeBatch(
            Change.DeleteMembership,
            removed.map { arrayOf(it.folderId, it.siteId, it.kind.name, it.targetId) },
        ) ?: removed.forEach { checkNotNull(dao).removeMembership(it.folderId, it.siteId, it.kind, it.targetId) }
        val now = clock()
        val rows = folderIds.map { folderId ->
            FavoriteFolderItemEntity(folderId, item.siteId.value, item.kind, item.targetId, now)
        }
        if (rows.isNotEmpty()) addMemberships(rows)
    }

    suspend fun removeItemFromAllFolders(item: FavoriteItem) {
        transactionRunner.write(Change.UnassignItem, item.siteId.value, item.kind.name, item.targetId)
            ?: checkNotNull(dao).removeFromAllFolders(item.siteId.value, item.kind, item.targetId)
    }
}
