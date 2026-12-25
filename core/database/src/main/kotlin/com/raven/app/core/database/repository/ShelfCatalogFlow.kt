package com.raven.app.core.database.repository

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.Select
import com.raven.app.core.database.dao.DownloadCatalogRow
import com.raven.app.core.database.domain.SmartShelfEvaluator
import com.raven.app.core.database.filterLibraryMedia
import com.raven.app.core.database.mapper.toDomain
import com.raven.app.core.database.model.SmartShelfEntry
import com.raven.app.core.database.read
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.ShelfItem
import com.raven.app.core.model.SmartShelf
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.WatchProgress
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn

private const val CATALOG_SHARE_STOP_TIMEOUT_MS: Long = 5_000L

/**
 * Catalog flow assembly and smart-shelf evaluation extracted from [ShelfRepository].
 */
internal class ShelfCatalogFlow(
    private val transactionRunner: DatabaseTransactionRunner,
    private val daos: ShelfDaos,
    private val mediaTagCacheRepository: MediaTagCacheRepository?,
    private val privateLibrary: PrivateLibraryAccess?,
    private val dispatchers: AppDispatchers,
    private val catalogRuntime: SmartShelfCatalogRuntime,
    private val smartShelves: SmartShelfStore,
    private val clock: () -> Long,
) {
    @OptIn(FlowPreview::class)
    private fun buildCatalogFlow(): Flow<List<SmartShelfEntry>> {
        val progressAndFavs = combine(
            transactionRunner.read(Select.Watches, native = { watches(it) }) {
                checkNotNull(daos.watchProgressDao).observeAll()
            }.map { rows -> rows.map { it.toDomain() } },
            transactionRunner.read(Select.Readings, native = { readings(it) }) {
                checkNotNull(daos.readingProgressDao).observeAll()
            }.map { rows -> rows.map { it.toDomain() } },
            transactionRunner.read(Select.MediaFavorites, native = { favorites(it) }) {
                checkNotNull(daos.favoriteDao).observeMediaFavorites()
            }.map { rows -> rows.map { it.toDomain() } },
        ) { watches, readings, favs -> Triple(watches, readings, favs) }

        val catalogDownloads = (
            transactionRunner.read(Select.DownloadCatalog, native = { catalogDownloads(it) }) {
                daos.libraryQueryDao?.observeDownloadCatalogRows()
            }
                ?: checkNotNull(daos.downloadItemDao).observeAll().map { rows ->
                    rows.map { row ->
                        DownloadCatalogRow(
                            id = row.id,
                            siteId = row.siteId,
                            mediaId = row.mediaId,
                            url = row.url,
                            title = row.title,
                            coverUrl = row.coverUrl,
                            kind = row.kind,
                            status = row.status,
                            createdAt = row.createdAt,
                            updatedAt = if (row.status == DownloadStatus.COMPLETED) row.updatedAt else row.createdAt,
                        )
                    }
                }
            ).distinctUntilChanged()
            .map { rows -> rows.map(DownloadCatalogRow::toCatalogDownloadItem) }

        val shelvesAndDownloads = combine(
            transactionRunner.read(Select.AllShelfItems, native = { observeItems(it) }) {
                checkNotNull(daos.shelfItemDao).observeAll()
            }.map { rows -> rows.map { it.toDomain() } },
            catalogDownloads,
        ) { shelfItems, downloads -> shelfItems to downloads }

        val cachedTags = mediaTagCacheRepository?.observeAllTags() ?: flowOf(emptyMap())

        val rawCombined = combine(
            progressAndFavs,
            shelvesAndDownloads,
            cachedTags,
        ) { progress, saved, tags ->
            CatalogInputs(
                watches = progress.first,
                readings = progress.second,
                favorites = progress.third,
                shelfItems = saved.first,
                downloads = saved.second,
                cachedTags = tags,
            )
        }
        val debounceMs = catalogRuntime.debounceMs
        val debounced = if (debounceMs > 0L) rawCombined.debounce(debounceMs) else rawCombined
        return debounced
            .map { input ->
                SmartShelfEvaluator.buildCatalog(
                    watchProgress = input.watches,
                    readingProgress = input.readings,
                    favorites = input.favorites,
                    shelfItems = input.shelfItems,
                    downloads = input.downloads,
                    cachedTags = input.cachedTags,
                )
            }
            .distinctUntilChanged()
            .flowOn(dispatchers.default)
    }

    private val sharedCatalog: Flow<List<SmartShelfEntry>>? = catalogRuntime.scope?.let { scope ->
        buildCatalogFlow().shareIn(
            scope = scope,
            started = SharingStarted.WhileSubscribed(CATALOG_SHARE_STOP_TIMEOUT_MS),
            replay = 1,
        )
    }

    // Apply visibility after replay, in the consumer's flow.
    fun observeCatalog(): Flow<List<SmartShelfEntry>> = (sharedCatalog ?: buildCatalogFlow())
        .filterLibraryMedia(privateLibrary, SmartShelfEntry::siteId, SmartShelfEntry::mediaId)
        .distinctUntilChanged()

    private class CatalogInputs(
        val watches: List<WatchProgress>,
        val readings: List<ReadingProgress>,
        val favorites: List<FavoriteItem>,
        val shelfItems: List<ShelfItem>,
        val downloads: List<DownloadItem>,
        val cachedTags: Map<String, List<TagRef>>,
    )

    fun observeSmartShelfEntries(
        smartShelf: SmartShelf,
        nowProvider: () -> Long = clock,
    ): Flow<List<SmartShelfEntry>> =
        observeCatalog().map { catalog ->
            SmartShelfEvaluator.evaluate(smartShelf, catalog, now = nowProvider())
        }

    fun observeSmartShelfMatchCount(smartShelf: SmartShelf): Flow<Int> =
        observeCatalog().map { catalog ->
            SmartShelfEvaluator.countMatches(smartShelf, catalog, now = clock())
        }.distinctUntilChanged()

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeSmartShelfEntries(
        smartShelfId: String,
        nowProvider: () -> Long = clock,
    ): Flow<List<SmartShelfEntry>> =
        smartShelves.observeSmartShelf(smartShelfId).flatMapLatest { shelf ->
            if (shelf == null) flowOf(emptyList()) else observeSmartShelfEntries(shelf, nowProvider)
        }
}
