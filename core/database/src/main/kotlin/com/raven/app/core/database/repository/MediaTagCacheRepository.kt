package com.raven.app.core.database.repository

import com.raven.app.core.database.Change
import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.RustConnectionTransactionRunner
import com.raven.app.core.database.Select
import com.raven.app.core.database.dao.LibraryQueryDao
import com.raven.app.core.database.dao.MediaTagCacheDao
import com.raven.app.core.database.entity.MediaTagCacheEntity
import com.raven.app.core.database.nativeRoom
import com.raven.app.core.database.read
import com.raven.app.core.database.write
import com.raven.app.core.database.writeBatch
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn

/**
 * Caches detail-page tags seen for `(siteId, mediaId)` (bounded to the 5,000 most recent items)
 * for library tag filters and recommendation scoring.
 */
class MediaTagCacheRepository(
    private val mediaTagCacheDao: MediaTagCacheDao? = null,
    private val transactionRunner: DatabaseTransactionRunner,
    private val maxEntries: Int = MediaTagCacheDao.MAX_CACHED_MEDIA,
    private val clock: () -> Long = System::currentTimeMillis,
    private val isIncognito: suspend (SiteId?) -> Boolean = { false },
    private val libraryQueryDao: LibraryQueryDao? = null,
    private val sharedScope: CoroutineScope? = null,
) {
    private val sharedAllRows: Flow<Pair<Map<String, List<TagRef>>, Map<String, List<TagRef>>>>? =
        sharedScope?.let { scope ->
            observeRows()
                .map(::toSnapshot)
                .shareIn(scope, SharingStarted.WhileSubscribed(5_000), replay = 1)
        }
    /**
     * Observes cached tags for [siteId], keyed by `MediaItem.compositeKey` (`"${siteId.value}:$mediaId"`).
     */
    fun observeTagsBySite(siteId: SiteId): Flow<Map<String, List<TagRef>>> =
        transactionRunner.read(Select.TagRowsBySite, siteId.value, native = { observeTags(it) }) {
            checkNotNull(mediaTagCacheDao).observeBySite(siteId.value)
        }.map(::toCompositeKeyMap)

    /**
     * Observes all cached tags across all sites, keyed by `MediaItem.compositeKey` (`"${siteId.value}:$mediaId"`).
     */
    fun observeAllTags(): Flow<Map<String, List<TagRef>>> =
        allRows().map { it.first }

    /** Observes site-provided author tags, keyed by `MediaItem.compositeKey`. */
    fun observeAllAuthors(): Flow<Map<String, List<TagRef>>> =
        allRows().map { it.second }

    suspend fun getTags(siteId: SiteId, mediaId: String): List<TagRef> {
        if (mediaId.isBlank()) return emptyList()
        val entity = getRow(siteId.value, mediaId) ?: return emptyList()
        return listOf(entity.tagsJson).decodedTagRows().single()
    }

    /**
     * Batch-loads cached tags for [mediaIds] on [siteId], keyed by `MediaItem.compositeKey`.
     */
    suspend fun getTagsBySiteAndIds(
        siteId: SiteId,
        mediaIds: Collection<String>,
    ): Map<String, List<TagRef>> {
        val cleanIds = mediaIds.asSequence().map(String::trim).filter(String::isNotEmpty).distinct().toList()
        if (cleanIds.isEmpty()) return emptyMap()
        val entities = loadExistingBySite(siteId.value, cleanIds)
        return toCompositeKeyMap(entities)
    }

    /**
     * Batch-loads cached tags for arbitrary `(siteId, mediaId)` pairs, keyed by `MediaItem.compositeKey`
     */
    suspend fun getTagsForMediaKeys(
        keys: Collection<Pair<SiteId, String>>,
    ): Map<String, List<TagRef>> {
        if (keys.isEmpty()) return emptyMap()
        val grouped = keys.groupBy({ it.first }, { it.second })
        return buildMap(keys.size) {
            for ((siteId, ids) in grouped) {
                putAll(getTagsBySiteAndIds(siteId, ids))
            }
        }
    }

    suspend fun upsertTags(
        siteId: SiteId,
        mediaId: String,
        tags: Collection<TagRef>,
        bypassIncognito: Boolean = false,
    ) {
        upsertBatch(mapOf((siteId to mediaId) to tags), bypassIncognito)
    }

    suspend fun upsertBatch(
        entries: Map<Pair<SiteId, String>, Collection<TagRef>>,
        bypassIncognito: Boolean = false,
    ) {
        val allowed = entries.entries.filter { it.key.second.isNotBlank() && it.value.isNotEmpty() }
            .groupBy { it.key.first }
            .filterKeys { bypassIncognito || !isIncognito(it) }
        if (allowed.isEmpty()) return
        val now = clock()
        transactionRunner {
            val written = allowed.entries.sumOf { (site, rows) ->
                val existing = loadExistingBySite(site.value, rows.map { it.key.second }).associateBy { it.mediaId }
                rows.chunked(UPSERT_CHUNK_SIZE).sumOf { chunk -> writeBatch(chunk, existing, now) }
            }
            if (written > 0) transactionRunner.write(Change.PruneTags, maxEntries) ?: checkNotNull(mediaTagCacheDao).prune(maxEntries)
        }
    }

    private suspend fun writeBatch(
        rows: List<Map.Entry<Pair<SiteId, String>, Collection<TagRef>>>,
        existing: Map<String, MediaTagCacheEntity>,
        now: Long,
    ): Int {
        val old = rows.map { existing[it.key.second]?.tagsJson ?: "[]" }.decodedTagRows()
        val encoded = rows.mapIndexed { i, entry -> TagUpdate(old[i], entry.value) }.encodedTagUpdates()
        val changes = rows.mapIndexedNotNull { i, entry ->
            val (site, mediaId) = entry.key
            val json = encoded[i] ?: return@mapIndexedNotNull null
            MediaTagCacheEntity(
                siteId = site.value, mediaId = mediaId, tagsJson = json,
                authorsJson = existing[mediaId]?.authorsJson ?: "[]", updatedAt = now,
            )
        }
        if (changes.isNotEmpty()) {
            transactionRunner.nativeRoom?.writeBatch(Change.SaveTags, changes.map { it.arguments() })
                ?: checkNotNull(mediaTagCacheDao).upsertAll(changes)
        }
        return changes.size
    }

    suspend fun upsertAuthors(
        siteId: SiteId,
        mediaId: String,
        authors: Collection<TagRef>,
    ) {
        if (mediaId.isBlank()) return
        val encoded = listOf(TagUpdate(emptyList(), authors)).encodedTagUpdates().single() ?: "[]"
        transactionRunner {
            val existingRow = getRow(siteId.value, mediaId)
            // Preserve cached tags; only replace the author column.
            val row = MediaTagCacheEntity(
                siteId = siteId.value,
                mediaId = mediaId,
                tagsJson = existingRow?.tagsJson ?: "[]",
                authorsJson = encoded,
                updatedAt = clock(),
            )
            transactionRunner.write(Change.SaveTags, *row.arguments()) ?: checkNotNull(mediaTagCacheDao).upsert(row)
        }
    }

    private fun observeRows() = transactionRunner.read(Select.TagRows, native = { observeTags(it) }) {
        checkNotNull(mediaTagCacheDao).observeAll()
    }

    private fun allRows(): Flow<Pair<Map<String, List<TagRef>>, Map<String, List<TagRef>>>> =
        sharedAllRows ?: observeRows().map(::toSnapshot)

    private fun toSnapshot(
        rows: List<MediaTagCacheEntity>,
    ): Pair<Map<String, List<TagRef>>, Map<String, List<TagRef>>> {
        val tags = HashMap<String, List<TagRef>>(rows.size)
        val authors = HashMap<String, List<TagRef>>(rows.size)
        rows.chunked(SQLITE_BIND_CHUNK_SIZE).forEach { chunk ->
            val decodedTags = chunk.map(MediaTagCacheEntity::tagsJson).decodedTagRows()
            val decodedAuthors = chunk.map(MediaTagCacheEntity::authorsJson).decodedTagRows()
            chunk.forEachIndexed { index, row ->
                val key = "${row.siteId}:${row.mediaId}"
                if (decodedTags[index].isNotEmpty()) tags[key] = decodedTags[index]
                if (decodedAuthors[index].isNotEmpty()) authors[key] = decodedAuthors[index]
            }
        }
        return tags to authors
    }

    private suspend fun getRow(siteId: String, mediaId: String) =
        transactionRunner.read(Select.TagRow, siteId, mediaId, native = { tag(it) }) {
            checkNotNull(mediaTagCacheDao).getOne(siteId, mediaId)
        }

    private fun MediaTagCacheEntity.arguments() = arrayOf<Any?>(siteId, mediaId, tagsJson, authorsJson, updatedAt)

    private suspend fun loadExistingBySite(
        siteId: String,
        mediaIds: List<String>,
    ): List<MediaTagCacheEntity> {
        if (mediaIds.isEmpty()) return emptyList()
        if (mediaIds.size == 1) return listOfNotNull(getRow(siteId, mediaIds.single()))
        if (transactionRunner is RustConnectionTransactionRunner || libraryQueryDao != null) {
            return mediaIds.distinct()
                .chunked(SQLITE_BIND_CHUNK_SIZE)
                .flatMap { chunk ->
                    transactionRunner.read(Select.TagRowsByIds, siteId, *chunk.toTypedArray(), native = { tags(it) }) {
                        checkNotNull(libraryQueryDao).getMediaTagsBySiteAndIds(siteId, chunk)
                    }
                }
        }
        val wanted = mediaIds.toHashSet()
        return transactionRunner.read(Select.TagRowsBySite, siteId, native = { tags(it) }) {
            checkNotNull(mediaTagCacheDao).getBySite(siteId)
        }.filter { it.mediaId in wanted }
    }

    suspend fun clearSite(siteId: SiteId) {
        transactionRunner.write(Change.DeleteSiteTags, siteId.value) ?: checkNotNull(mediaTagCacheDao).deleteBySite(siteId.value)
    }

    suspend fun clearAll() {
        transactionRunner.write(Change.DeleteAllTags) ?: checkNotNull(mediaTagCacheDao).deleteAll()
    }

    private fun toCompositeKeyMap(
        rows: List<MediaTagCacheEntity>,
        json: (MediaTagCacheEntity) -> String = MediaTagCacheEntity::tagsJson,
    ): Map<String, List<TagRef>> = buildMap(rows.size) {
        rows.chunked(SQLITE_BIND_CHUNK_SIZE).forEach { chunk ->
            val decoded = chunk.map(json).decodedTagRows()
            chunk.forEachIndexed { index, row ->
                if (decoded[index].isNotEmpty()) put("${row.siteId}:${row.mediaId}", decoded[index])
            }
        }
    }

    companion object {
        private const val UPSERT_CHUNK_SIZE: Int = 200
        private const val SQLITE_BIND_CHUNK_SIZE: Int = 500
    }
}
