package com.raven.app.core.database.repository

import com.raven.app.core.database.dao.DownloadItemDao
import com.raven.app.core.database.dao.FavoriteDao
import com.raven.app.core.database.dao.LibraryQueryDao
import com.raven.app.core.database.dao.ReadingProgressDao
import com.raven.app.core.database.dao.ShelfDao
import com.raven.app.core.database.dao.ShelfItemDao
import com.raven.app.core.database.dao.SmartShelfDao
import com.raven.app.core.database.dao.WatchProgressDao
import kotlinx.coroutines.CoroutineScope

/** DAO bundle consumed by [ShelfRepository] and its [ShelfCatalogFlow] evaluation pipeline. */
data class ShelfDaos(
    val shelfDao: ShelfDao? = null,
    val shelfItemDao: ShelfItemDao? = null,
    val smartShelfDao: SmartShelfDao? = null,
    val watchProgressDao: WatchProgressDao? = null,
    val readingProgressDao: ReadingProgressDao? = null,
    val favoriteDao: FavoriteDao? = null,
    val downloadItemDao: DownloadItemDao? = null,
    val libraryQueryDao: LibraryQueryDao? = null,
)

/** Runtime knobs for the shared smart-shelf catalog flow (scope + debounce window). */
data class SmartShelfCatalogRuntime(
    val scope: CoroutineScope? = null,
    val debounceMs: Long = 0L,
)
