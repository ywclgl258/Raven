package com.raven.app.core.database.repository

import com.raven.app.core.database.converter.RavenTypeConverters
import com.raven.app.core.database.dao.MediaTagOverrideDao
import com.raven.app.core.database.entity.MediaTagOverrideEntity
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Per-work custom tag overrides. Highest priority over the site tag cache: an override replaces the
 * work's tag list for grouping, filtering and local search, and is never written by tag-cache
 * fetches or pruning.
 */
class MediaTagOverrideRepository(
    private val dao: MediaTagOverrideDao,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** Map keyed by `"$siteId:$mediaId"` → overridden tags. */
    fun observeAll(): Flow<Map<String, List<TagRef>>> = dao.observeAll().map { rows ->
        rows.associate { "${it.siteId}:${it.mediaId}" to decode(it) }
    }

    suspend fun get(siteId: SiteId, mediaId: String): List<TagRef> =
        dao.get(siteId.value, mediaId)?.let(::decode).orEmpty()

    suspend fun set(siteId: SiteId, mediaId: String, tags: List<TagRef>) {
        if (mediaId.isBlank()) return
        if (tags.isEmpty()) {
            dao.delete(siteId.value, mediaId)
            return
        }
        dao.upsert(
            MediaTagOverrideEntity(
                siteId = siteId.value,
                mediaId = mediaId,
                tagsJson = RavenTypeConverters.encodeTagRefList(tags),
                updatedAt = clock(),
            ),
        )
    }

    suspend fun clear(siteId: SiteId, mediaId: String) = dao.delete(siteId.value, mediaId)

    suspend fun clearBySite(siteId: SiteId) = dao.deleteBySite(siteId.value)

    private fun decode(entity: MediaTagOverrideEntity): List<TagRef> =
        RavenTypeConverters.decodeTagRefList(entity.tagsJson)
}
