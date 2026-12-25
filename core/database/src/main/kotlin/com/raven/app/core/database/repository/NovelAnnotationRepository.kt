package com.raven.app.core.database.repository

import com.raven.app.core.database.Change
import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.Select
import com.raven.app.core.database.dao.NovelAnnotationDao
import com.raven.app.core.database.insert
import com.raven.app.core.database.mapper.annotationRows
import com.raven.app.core.database.mapper.toDomain
import com.raven.app.core.database.nativeRoom
import com.raven.app.core.database.read
import com.raven.app.core.database.write
import com.raven.app.core.database.writeBatch
import com.raven.app.core.model.NovelAnnotation
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Novel bookmarks / highlights / notes. Writes are dropped for incognito sites so private
 * reading never leaves annotations on disk (readers still observe an empty in-memory list).
 */
class NovelAnnotationRepository(
    private val dao: NovelAnnotationDao? = null,
    private val transactionRunner: DatabaseTransactionRunner? = null,
    private val isIncognito: suspend (SiteId) -> Boolean = { false },
) {
    /** Ordered chapter → block → character, the natural scroll order inside a book. */
    fun observeForBook(siteId: SiteId, mediaId: String): Flow<List<NovelAnnotation>> =
        transactionRunner.read(Select.BookAnnotations, siteId.value, mediaId, native = { annotations(it) }) {
            checkNotNull(dao).observeForBook(siteId.value, mediaId)
        }.map { rows -> rows.map { it.toDomain() } }

    /** Most recent first, for a "bookmarks & notes" overview sheet. */
    fun observeRecentForBook(siteId: SiteId, mediaId: String): Flow<List<NovelAnnotation>> =
        transactionRunner.read(Select.RecentAnnotations, siteId.value, mediaId, native = { annotations(it) }) {
            checkNotNull(dao).observeRecentForBook(siteId.value, mediaId)
        }.map { rows -> rows.map { it.toDomain() } }

    /**
     * Inserts a new annotation (`id = 0`) or updates an existing one. Returns the row id, or
     * `0` when the write was skipped because the site is incognito. Explicit user actions pass
     * `bypassIncognito = true`, mirroring `SearchHistoryRepository.recordSearch`.
     */
    suspend fun upsert(annotation: NovelAnnotation, bypassIncognito: Boolean = false): Long {
        if (!bypassIncognito && isIncognito(annotation.siteId)) return NovelAnnotation.ID_UNASSIGNED
        val row = listOf(annotation).annotationRows().single()
        return transactionRunner.insert(Change.SaveAnnotation, row.arguments()) ?: checkNotNull(dao).upsert(row)
    }

    suspend fun delete(id: Long) {
        transactionRunner.write(Change.DeleteAnnotation, id) ?: checkNotNull(dao).deleteById(id)
    }

    /** Export path: all rows for the encrypted backup. */
    suspend fun getAllRows(): List<NovelAnnotation> =
        transactionRunner.read(Select.Annotations, native = { loadNovelAnnotation(it) }) { checkNotNull(dao).getAll() }.map { it.toDomain() }

    suspend fun replaceAllRows(rows: List<NovelAnnotation>) {
        val entities = rows.annotationRows()
        transactionRunner.nativeRoom?.writeBatch(Change.SaveAnnotation, entities.map { it.arguments() })
            ?: checkNotNull(dao).upsertAll(entities)
    }

    suspend fun deleteAll() {
        transactionRunner.write(Change.ClearAnnotations) ?: checkNotNull(dao).deleteAll()
    }
}
