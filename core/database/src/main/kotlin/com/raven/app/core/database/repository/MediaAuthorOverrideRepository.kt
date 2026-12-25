package com.raven.app.core.database.repository

import com.raven.app.core.database.Change
import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.Select
import com.raven.app.core.database.converter.RavenTypeConverters
import com.raven.app.core.database.dao.MediaAuthorOverrideDao
import com.raven.app.core.database.entity.MediaAuthorOverrideEntity
import com.raven.app.core.database.read
import com.raven.app.core.database.write
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Per-work author-tag overrides. Highest priority over the site-provided author cache: an override
 * is consulted for grouping, display and search, and is never written by tag-cache fetches/prunes.
 */
class MediaAuthorOverrideRepository(
    private val dao: MediaAuthorOverrideDao? = null,
    private val clock: () -> Long = System::currentTimeMillis,
    private val transactionRunner: DatabaseTransactionRunner? = null,
) {
    /** Map keyed by `"$siteId:$mediaId"` → overridden author tags. */
    fun observeAll(): Flow<Map<String, List<TagRef>>> =
        transactionRunner.read(Select.AuthorOverrides, native = { authorOverrides(it) }) {
            checkNotNull(dao).observeAll()
        }.map { rows -> rows.associate { "${it.siteId}:${it.mediaId}" to decode(it) } }

    suspend fun get(siteId: SiteId, mediaId: String): List<TagRef> =
        transactionRunner.read(Select.AuthorOverride, siteId.value, mediaId, native = { authorOverride(it) }) {
            checkNotNull(dao).get(siteId.value, mediaId)
        }?.let(::decode).orEmpty()

    suspend fun set(siteId: SiteId, mediaId: String, authors: List<TagRef>) {
        if (mediaId.isBlank()) return
        if (authors.isEmpty()) {
            clear(siteId, mediaId)
            return
        }
        val row = MediaAuthorOverrideEntity(
            siteId = siteId.value,
            mediaId = mediaId,
            authorsJson = RavenTypeConverters.encodeTagRefList(authors),
            updatedAt = clock(),
        )
        transactionRunner.write(Change.SaveAuthorOverride, row.siteId, row.mediaId, row.authorsJson, row.updatedAt)
            ?: checkNotNull(dao).upsert(row)
    }

    suspend fun clear(siteId: SiteId, mediaId: String) {
        transactionRunner.write(Change.ClearAuthorOverride, siteId.value, mediaId) ?: checkNotNull(dao).delete(siteId.value, mediaId)
    }

    suspend fun clearBySite(siteId: SiteId) {
        transactionRunner.write(Change.ClearAuthorOverrides, siteId.value) ?: checkNotNull(dao).deleteBySite(siteId.value)
    }

    private fun decode(entity: MediaAuthorOverrideEntity): List<TagRef> =
        RavenTypeConverters.decodeTagRefList(entity.authorsJson)
}
