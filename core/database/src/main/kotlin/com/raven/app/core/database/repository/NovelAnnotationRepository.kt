package com.raven.app.core.database.repository

import com.raven.app.core.database.dao.NovelAnnotationDao
import com.raven.app.core.database.mapper.toDomain
import com.raven.app.core.database.mapper.toEntity
import com.raven.app.core.model.NovelAnnotation
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Novel bookmarks / highlights / notes. Writes are dropped for incognito sites so private
 * reading never leaves annotations on disk (readers still observe an empty in-memory list).
 */
class NovelAnnotationRepository(
    private val dao: NovelAnnotationDao,
    private val isIncognito: suspend (SiteId) -> Boolean = { false },
) {
    /** Ordered chapter → block → character, the natural scroll order inside a book. */
    fun observeForBook(siteId: SiteId, mediaId: String): Flow<List<NovelAnnotation>> =
        dao.observeForBook(siteId.value, mediaId).map { rows -> rows.map { it.toDomain() } }

    /** Most recent first, for a "bookmarks & notes" overview sheet. */
    fun observeRecentForBook(siteId: SiteId, mediaId: String): Flow<List<NovelAnnotation>> =
        dao.observeRecentForBook(siteId.value, mediaId).map { rows -> rows.map { it.toDomain() } }

    /**
     * Inserts a new annotation (`id = 0`) or updates an existing one. Returns the row id, or
     * `0` when the write was skipped because the site is incognito. Explicit user actions pass
     * `bypassIncognito = true`, mirroring `SearchHistoryRepository.recordSearch`.
     */
    suspend fun upsert(annotation: NovelAnnotation, bypassIncognito: Boolean = false): Long {
        if (!bypassIncognito && isIncognito(annotation.siteId)) return NovelAnnotation.ID_UNASSIGNED
        return dao.upsert(annotation.toEntity())
    }

    suspend fun delete(id: Long) = dao.deleteById(id)

    /** Export path: all rows for the encrypted backup. */
    suspend fun getAllRows(): List<NovelAnnotation> = dao.getAll().map { it.toDomain() }

    suspend fun replaceAllRows(rows: List<NovelAnnotation>) = dao.upsertAll(rows.map { it.toEntity() })

    suspend fun deleteAll() = dao.deleteAll()
}
