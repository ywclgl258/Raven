package com.raven.app.core.database.repository

import com.raven.app.core.database.Change
import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.Select
import com.raven.app.core.database.dao.ShelfDao
import com.raven.app.core.database.dao.ShelfItemDao
import com.raven.app.core.database.entity.ShelfEntity
import com.raven.app.core.database.mapper.toDomain
import com.raven.app.core.database.mapper.toEntity
import com.raven.app.core.database.read
import com.raven.app.core.database.write
import com.raven.app.core.model.Shelf
import java.util.UUID

/**
 * Shelf-level mutations (hidden flag, create, update, delete) extracted from [ShelfRepository]
 * so the public repository stays a thin delegate.
 */
internal class ShelfCrudOperations(
    private val shelfDao: ShelfDao? = null,
    private val shelfItemDao: ShelfItemDao? = null,
    private val transactionRunner: DatabaseTransactionRunner,
    private val clock: () -> Long,
    private val privateLibrary: PrivateLibraryAccess?,
    private val ensureWatchLater: suspend () -> Unit,
    private val nextModifiedAt: (Long) -> Long,
) {
    private suspend fun findShelf(id: String) =
        transactionRunner.read(Select.Shelf, id, native = { shelf(it) }) { checkNotNull(shelfDao).getById(id) }

    private suspend fun save(row: ShelfEntity) {
        transactionRunner.write(Change.SaveShelf, *row.arguments()) ?: checkNotNull(shelfDao).upsert(row)
    }

    suspend fun setShelfHidden(shelfId: String, hidden: Boolean) {
        check(privateLibrary?.session?.value?.unlocked == true)
        transactionRunner {
            val shelf = requireNotNull(findShelf(shelfId))
            require(!shelf.isSystem) { "内置片单不支持隐藏" }
            if (shelf.isHidden != hidden) {
                save(shelf.copy(isHidden = hidden, modifiedAt = nextModifiedAt(shelf.modifiedAt)))
            }
        }
    }

    suspend fun createShelf(
        name: String,
        note: String = "",
        isPinned: Boolean = false,
        id: String = UUID.randomUUID().toString(),
    ): Shelf {
        val cleanName = name.trim()
        val cleanNote = note.trim()
        require(cleanName.length in 1..ShelfRepository.MAX_SHELF_NAME_LENGTH) {
            "Shelf name must be 1..${ShelfRepository.MAX_SHELF_NAME_LENGTH} characters"
        }
        require(cleanNote.length <= ShelfRepository.MAX_SHELF_NOTE_LENGTH) {
            "Shelf note must be at most ${ShelfRepository.MAX_SHELF_NOTE_LENGTH} characters"
        }
        require(id.isNotBlank() && id != Shelf.WATCH_LATER_ID) {
            "Invalid custom shelf id"
        }
        val now = clock()
        val shelf = Shelf(
            id = id,
            name = cleanName,
            note = cleanNote,
            isPinned = isPinned,
            isSystem = false,
            coverCompositeKey = null,
            createdAt = now,
            modifiedAt = now,
        )
        save(shelf.toEntity())
        return shelf
    }

    suspend fun updateShelf(
        shelfId: String,
        name: String? = null,
        note: String? = null,
        isPinned: Boolean? = null,
        coverCompositeKey: String? = null,
        clearCover: Boolean = false,
    ): Shelf = transactionRunner {
        if (shelfId == Shelf.WATCH_LATER_ID) ensureWatchLater()
        val existing = requireNotNull(findShelf(shelfId)) { "Shelf not found: $shelfId" }.toDomain()

        val nextName = name?.trim() ?: existing.name
        val nextNote = note?.trim() ?: existing.note
        val nextPinned = isPinned ?: existing.isPinned
        val nextCover = when {
            clearCover -> null
            coverCompositeKey != null -> coverCompositeKey.trim().takeIf(String::isNotEmpty)
            else -> existing.coverCompositeKey
        }

        require(nextName.length in 1..ShelfRepository.MAX_SHELF_NAME_LENGTH) {
            "Shelf name must be 1..${ShelfRepository.MAX_SHELF_NAME_LENGTH} characters"
        }
        require(nextNote.length <= ShelfRepository.MAX_SHELF_NOTE_LENGTH) {
            "Shelf note must be at most ${ShelfRepository.MAX_SHELF_NOTE_LENGTH} characters"
        }
        if (shelfId == Shelf.WATCH_LATER_ID) {
            require(nextName == existing.name) { "Built-in watch-later shelf cannot be renamed" }
        }
        if (nextCover != null) {
            val items =
                transactionRunner.read(Select.ShelfItems, shelfId, native = { shelfItems(it) }) {
                    checkNotNull(shelfItemDao).getByShelf(shelfId)
                }
            require(items.any { "${it.siteId}:${it.mediaId}" == nextCover }) {
                "Cover item $nextCover is not in shelf $shelfId"
            }
        }

        val updated = existing.copy(
            name = nextName,
            note = nextNote,
            isPinned = nextPinned,
            coverCompositeKey = nextCover,
            modifiedAt = nextModifiedAt(existing.modifiedAt),
        )
        save(updated.toEntity())
        updated
    }

    suspend fun deleteShelf(shelfId: String) {
        require(shelfId != Shelf.WATCH_LATER_ID) { "Built-in watch-later shelf cannot be deleted" }
        transactionRunner.write(Change.DeleteShelf, shelfId) ?: checkNotNull(shelfDao).deleteById(shelfId)
    }
}
