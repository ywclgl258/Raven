package com.raven.app.core.database.repository

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.database.RustConnectionTransactionRunner
import com.raven.app.core.database.dao.DownloadCatalogRow
import com.raven.app.core.database.domain.SmartShelfEvaluator
import com.raven.app.core.database.mapper.toDomain
import com.raven.app.core.database.model.SmartShelfEntry
import com.raven.app.core.database.model.SmartShelfOverview
import com.raven.app.core.database.rustRunner
import com.raven.app.core.database.withLibraryVisibility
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
    private fun daoCatalog(): Flow<List<SmartShelfEntry>> {
        val progressAndFavs = combine(
            checkNotNull(daos.watchProgressDao).observeAll().map { rows -> rows.map { it.toDomain() } },
            checkNotNull(daos.readingProgressDao).observeAll().map { rows -> rows.map { it.toDomain() } },
            checkNotNull(daos.favoriteDao).observeMediaFavorites().map { rows -> rows.map { it.toDomain() } },
        ) { watches, readings, favs -> Triple(watches, readings, favs) }

        val catalogDownloads = (
            daos.libraryQueryDao?.observeDownloadCatalogRows()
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
            checkNotNull(daos.shelfItemDao).observeAll().map { rows -> rows.map { it.toDomain() } },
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

    private data class Snapshot<T>(
        val entries: List<T>,
        val visibility: PrivateLibraryVisibility?,
    )

    private fun buildCatalogFlow(): Flow<Snapshot<SmartShelfEntry>> {
        val runner = transactionRunner.rustRunner
            ?: return daoCatalog().map { Snapshot(it, null) }
        return nativeSnapshots(runner) { runner.rustQueries.smartCatalog(it) }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun <T> nativeSnapshots(
        runner: RustConnectionTransactionRunner,
        query: suspend (PrivateLibraryVisibility?) -> List<T>,
    ): Flow<Snapshot<T>> {
        val visibility = privateLibrary?.observe() ?: flowOf(null)
        val tables = setOf(
            "shelves", "shelf_items", "favorites", "watch_progress", "reading_progress",
            "download_items", "media_tag_cache", "backup_restore_journal",
        )
        return visibility.flatMapLatest { policy ->
            if (policy?.restoring == true) flowOf(Snapshot(emptyList<T>(), policy))
            else runner.observeTables(tables, catalogRuntime.debounceMs) {
                Snapshot(query(policy), policy)
            }
        }.distinctUntilChanged()
    }

    private val sharedCatalog: Flow<Snapshot<SmartShelfEntry>>? = catalogRuntime.scope?.let { scope ->
        buildCatalogFlow().shareIn(
            scope = scope,
            started = SharingStarted.WhileSubscribed(CATALOG_SHARE_STOP_TIMEOUT_MS),
            replay = 1,
        )
    }

    // Discard stale results, including counts and inherited chapter metadata from unlocked reads.
    private fun <T> Flow<Snapshot<T>>.visible(): Flow<List<T>> =
        withLibraryVisibility(privateLibrary) { snapshot, current ->
            if (current?.restoring == true || snapshot.visibility != current) emptyList() else snapshot.entries
        }.distinctUntilChanged()

    fun observeCatalog(): Flow<List<SmartShelfEntry>> {
        val snapshots = sharedCatalog ?: buildCatalogFlow()
        if (transactionRunner.rustRunner != null) return snapshots.visible()
        return snapshots.withLibraryVisibility(privateLibrary) { snapshot, current ->
            snapshot.entries.visibleTo(current)
        }.distinctUntilChanged()
    }

    private fun List<SmartShelfEntry>.visibleTo(policy: PrivateLibraryVisibility?): List<SmartShelfEntry> =
        if (policy == null) this else filter { policy.allowsMedia(it.siteId, it.mediaId) }

    private class CatalogInputs(
        val watches: List<WatchProgress>,
        val readings: List<ReadingProgress>,
        val favorites: List<FavoriteItem>,
        val shelfItems: List<ShelfItem>,
        val downloads: List<DownloadItem>,
        val cachedTags: Map<String, List<TagRef>>,
    )

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeSmartShelfOverviews(
        policy: PrivateLibraryVisibility?,
        nowProvider: () -> Long,
    ): Flow<List<SmartShelfOverview>> =
        smartShelves.observeSmartShelves().flatMapLatest { shelves ->
            if (shelves.isEmpty()) flowOf(emptyList()) else overviews(shelves, policy, nowProvider)
        }

    private fun overviews(
        shelves: List<SmartShelf>,
        policy: PrivateLibraryVisibility?,
        nowProvider: () -> Long,
    ): Flow<List<SmartShelfOverview>> {
        val runner = transactionRunner.rustRunner
        if (runner == null || (privateLibrary == null && policy != null)) {
            return observeCatalog().map { catalog ->
                val visible = catalog.visibleTo(policy)
                val now = nowProvider()
                shelves.map { SmartShelfEvaluator.overview(it, visible, now) }
            }
        }
        return nativeSnapshots(runner) { current ->
            if (policy != null && policy != current) return@nativeSnapshots emptyList()
            val now = nowProvider()
            runner.readLocked { it.shelfOverviews(current, shelves, now) }
                ?: runner.rustQueries.smartCatalog(current).let { catalog ->
                    shelves.map { SmartShelfEvaluator.overview(it, catalog, now) }
                }
        }.visible()
    }

    fun observeSmartShelfEntries(
        smartShelf: SmartShelf,
        nowProvider: () -> Long = clock,
    ): Flow<List<SmartShelfEntry>> {
        val runner = transactionRunner.rustRunner
            ?: return observeCatalog().map { SmartShelfEvaluator.evaluate(smartShelf, it, nowProvider()) }
        return nativeSnapshots(runner) { current ->
            val now = nowProvider()
            runner.readLocked { it.shelfEntries(current, smartShelf, now) }
                ?: SmartShelfEvaluator.evaluate(smartShelf, runner.rustQueries.smartCatalog(current), now)
        }.visible()
    }

    fun observeSmartShelfMatchCount(smartShelf: SmartShelf): Flow<Int> =
        overviews(listOf(smartShelf), null, clock).map { it.singleOrNull()?.matchCount ?: 0 }.distinctUntilChanged()

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeSmartShelfEntries(
        smartShelfId: String,
        nowProvider: () -> Long = clock,
    ): Flow<List<SmartShelfEntry>> =
        smartShelves.observeSmartShelf(smartShelfId).flatMapLatest { shelf ->
            if (shelf == null) flowOf(emptyList()) else observeSmartShelfEntries(shelf, nowProvider)
        }
}
