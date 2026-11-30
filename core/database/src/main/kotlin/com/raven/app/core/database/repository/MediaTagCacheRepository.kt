package com.raven.app.core.database.repository

import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.converter.RavenTypeConverters
import com.raven.app.core.database.dao.LibraryQueryDao
import com.raven.app.core.database.dao.MediaTagCacheDao
import com.raven.app.core.database.entity.MediaTagCacheEntity
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Caches detail-page tags seen for `(siteId, mediaId)` (bounded to the 5,000 most recent items)
 * so [com.raven.app.core.common.ContentFilter] can block works whose listing cards omit tags.
 */
class MediaTagCacheRepository(
    private val mediaTagCacheDao: MediaTagCacheDao,
    private val transactionRunner: DatabaseTransactionRunner,
    private val maxEntries: Int = MediaTagCacheDao.MAX_CACHED_MEDIA,
    private val clock: () -> Long = System::currentTimeMillis,
    private val isIncognito: suspend (SiteId?) -> Boolean = { false },
    private val libraryQueryDao: LibraryQueryDao? = null,
) {
    /**
     * Observes cached tags for [siteId], keyed by `MediaItem.compositeKey` (`"${siteId.value}:$mediaId"`).
     */
    fun observeTagsBySite(siteId: SiteId): Flow<Map<String, List<TagRef>>> =
        mediaTagCacheDao.observeBySite(siteId.value).map(::toCompositeKeyMap)

    /**
     * Observes all cached tags across all sites, keyed by `MediaItem.compositeKey` (`"${siteId.value}:$mediaId"`).
     */
    fun observeAllTags(): Flow<Map<String, List<TagRef>>> =
        mediaTagCacheDao.observeAll().map(::toCompositeKeyMap)

    suspend fun getTags(siteId: SiteId, mediaId: String): List<TagRef> {
        if (mediaId.isBlank()) return emptyList()
        val entity = mediaTagCacheDao.getOne(siteId.value, mediaId) ?: return emptyList()
        return RavenTypeConverters.decodeTagRefList(entity.tagsJson)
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
     * for direct use as `extraTagsByMediaKey` in [com.raven.app.core.common.ContentFilter.filterAllowed].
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
        if (mediaId.isBlank() || tags.isEmpty()) return
        if (!bypassIncognito && isIncognito(siteId)) return
        val normalized = deduplicateTags(tags)
        if (normalized.isEmpty()) return
        transactionRunner {
            val existing = mediaTagCacheDao.getOne(siteId.value, mediaId)
                ?.let { RavenTypeConverters.decodeTagRefList(it.tagsJson) }
                .orEmpty()
            val merged = if (existing.isEmpty()) normalized else deduplicateTags(existing + normalized)
            mediaTagCacheDao.upsert(
                MediaTagCacheEntity(
                    siteId = siteId.value,
                    mediaId = mediaId,
                    tagsJson = RavenTypeConverters.encodeTagRefList(merged),
                    updatedAt = clock(),
                ),
            )
            mediaTagCacheDao.prune(maxEntries)
        }
    }

    suspend fun upsertBatch(
        entries: Map<Pair<SiteId, String>, Collection<TagRef>>,
        bypassIncognito: Boolean = false,
    ) {
        if (entries.isEmpty()) return
        val allowedEntries = LinkedHashMap<Pair<SiteId, String>, List<TagRef>>(entries.size)
        val incognitoBySite = HashMap<SiteId, Boolean>()
        for ((key, tags) in entries) {
            val (siteId, mediaId) = key
            if (mediaId.isBlank() || tags.isEmpty()) continue
            if (!bypassIncognito) {
                val blocked = incognitoBySite.getOrPut(siteId) { isIncognito(siteId) }
                if (blocked) continue
            }
            val normalized = deduplicateTags(tags)
            if (normalized.isNotEmpty()) {
                allowedEntries[key] = normalized
            }
        }
        if (allowedEntries.isEmpty()) return
        val now = clock()
        transactionRunner {
            val bySite = allowedEntries.entries.groupBy { it.key.first.value }
            val toUpsert = ArrayList<MediaTagCacheEntity>(allowedEntries.size)
            for ((siteIdValue, siteEntries) in bySite) {
                val mediaIds = siteEntries.map { it.key.second }
                val existingByMediaId = loadExistingBySite(siteIdValue, mediaIds)
                    .associateBy { it.mediaId }
                for ((key, normalized) in siteEntries) {
                    val mediaId = key.second
                    val existing = existingByMediaId[mediaId]
                        ?.let { RavenTypeConverters.decodeTagRefList(it.tagsJson) }
                        .orEmpty()
                    val merged = if (existing.isEmpty()) normalized else deduplicateTags(existing + normalized)
                    toUpsert.add(
                        MediaTagCacheEntity(
                            siteId = siteIdValue,
                            mediaId = mediaId,
                            tagsJson = RavenTypeConverters.encodeTagRefList(merged),
                            updatedAt = now,
                        ),
                    )
                }
            }
            if (toUpsert.isNotEmpty()) {
                toUpsert.chunked(UPSERT_CHUNK_SIZE).forEach { chunk ->
                    mediaTagCacheDao.upsertAll(chunk)
                }
                mediaTagCacheDao.prune(maxEntries)
            }
        }
    }

    private suspend fun loadExistingBySite(
        siteId: String,
        mediaIds: List<String>,
    ): List<MediaTagCacheEntity> {
        if (mediaIds.isEmpty()) return emptyList()
        if (libraryQueryDao != null) {
            return mediaIds.distinct()
                .chunked(SQLITE_BIND_CHUNK_SIZE)
                .flatMap { chunk -> libraryQueryDao.getMediaTagsBySiteAndIds(siteId, chunk) }
        }
        val wanted = mediaIds.toHashSet()
        return mediaTagCacheDao.getBySite(siteId).filter { it.mediaId in wanted }
    }

    suspend fun clearSite(siteId: SiteId) {
        mediaTagCacheDao.deleteBySite(siteId.value)
    }

    suspend fun clearAll() {
        mediaTagCacheDao.deleteAll()
    }

    private fun toCompositeKeyMap(rows: List<MediaTagCacheEntity>): Map<String, List<TagRef>> {
        if (rows.isEmpty()) return emptyMap()
        return buildMap(rows.size) {
            for (row in rows) {
                val decoded = RavenTypeConverters.decodeTagRefList(row.tagsJson)
                if (decoded.isNotEmpty()) {
                    put("${row.siteId}:${row.mediaId}", decoded)
                }
            }
        }
    }

    private fun deduplicateTags(tags: Collection<TagRef>): List<TagRef> {
        val seen = LinkedHashMap<String, TagRef>(tags.size)
        for (tag in tags) {
            val bare = TagDictionary.normalizeBareSlug(TagDictionary.splitNamespace(tag.slug).second)
            val labelBare = TagDictionary.normalizeBareSlug(TagDictionary.splitNamespace(tag.label).second)
            val keyBase = bare.ifEmpty { labelBare }
            if (keyBase.isEmpty()) continue
            val ns = tag.namespace.trim().lowercase()
            val dedupeKey = "$ns:$keyBase"
            seen.putIfAbsent(dedupeKey, tag)
        }
        return seen.values.toList()
    }

    companion object {
        private const val UPSERT_CHUNK_SIZE: Int = 200
        private const val SQLITE_BIND_CHUNK_SIZE: Int = 500
    }
}
