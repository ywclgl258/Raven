package com.raven.app.core.database.repository

import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.dao.ShelfItemDao
import com.raven.app.core.database.mapper.toDomain
import com.raven.app.core.database.model.ShelfWithSummary
import com.raven.app.core.database.withLibraryVisibility
import com.raven.app.core.model.Shelf
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/**
 * Builds shelf summaries (counts + preview covers) extracted from [ShelfRepository].
 */
internal class ShelfSummaryFlow(
    private val observeShelves: () -> Flow<List<Shelf>>,
    private val shelfItemDao: ShelfItemDao,
    private val privateLibrary: PrivateLibraryAccess?,
) {
    fun observeShelvesWithSummary(): Flow<List<ShelfWithSummary>> =
        combine(
            observeShelves(),
            shelfItemDao.observeAll().withLibraryVisibility(privateLibrary) { rows, policy ->
                rows.map { it.toDomain() }.filter {
                    policy?.allowsShelf(it.shelfId) != false && policy?.allowsMedia(it.siteId, it.mediaId) != false
                }
            },
        ) { shelves, allItems ->
            val itemsByShelf = allItems.groupBy { it.shelfId }
            shelves.map { shelf ->
                val items = itemsByShelf[shelf.id].orEmpty()
                val explicitCover = shelf.coverCompositeKey?.let { key ->
                    items.firstOrNull { it.compositeKey == key }?.coverUrl?.takeIf(String::isNotBlank)
                }
                val covers = if (explicitCover != null) {
                    listOf(explicitCover)
                } else {
                    items.mapNotNull { it.coverUrl.takeIf(String::isNotBlank) }.take(3)
                }
                ShelfWithSummary(
                    shelf = shelf,
                    itemCount = items.size,
                    completedCount = items.count { it.completed },
                    previewCoverUrls = covers,
                )
            }
        }
}
