package com.raven.app.core.database.repository

import com.raven.app.core.database.Change
import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.Select
import com.raven.app.core.database.dao.ReaderPreferencesDao
import com.raven.app.core.database.entity.ReaderPreferencesEntity
import com.raven.app.core.database.mapper.toDomain
import com.raven.app.core.database.mapper.toEntity
import com.raven.app.core.database.read
import com.raven.app.core.database.write
import com.raven.app.core.model.ReaderPreferences
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

/** Room-backed global `"*"`, per-site, and per-book [ReaderPreferences] access. */
internal class ReaderPreferencesAccess(
    private val readerPreferencesDao: ReaderPreferencesDao? = null,
    private val transactionRunner: DatabaseTransactionRunner? = null,
) {
    private fun observe(siteId: String, mediaId: String) =
        transactionRunner.read(Select.Reader, siteId, mediaId, native = { observeReader(it) }) {
            checkNotNull(readerPreferencesDao).observe(siteId, mediaId)
        }

    fun observeGlobalReaderPreferences(): Flow<ReaderPreferences> =
        observe(
            ReaderPreferencesEntity.GLOBAL_SITE_ID,
            ReaderPreferencesEntity.SITE_DEFAULT_MEDIA_ID,
        ).map { it?.toDomain() ?: ReaderPreferences() }

    fun observeSiteReaderPreferences(siteId: SiteId): Flow<ReaderPreferences?> =
        observe(
            siteId.value,
            ReaderPreferencesEntity.SITE_DEFAULT_MEDIA_ID,
        ).map { it?.toDomain() }

    fun observeBookReaderPreferences(siteId: SiteId, mediaId: String): Flow<ReaderPreferences?> =
        observe(siteId.value, mediaId).map { it?.toDomain() }

    /**
     * Resolves effective reader preferences for `(siteId, mediaId)`:
     * per-book override -> per-site override -> global default -> [ReaderPreferences] defaults.
     */
    fun observeEffectiveReaderPreferences(
        siteId: SiteId,
        mediaId: String,
    ): Flow<ReaderPreferences> =
        transactionRunner.read(
            Select.EffectiveReader, siteId.value, mediaId, siteId.value,
            native = { query ->
                observeReader(query).map { row ->
                    (row?.toDomain() ?: ReaderPreferences()).copy(siteId = siteId, mediaId = mediaId)
                }
            },
        ) {
            combine(
                observeBookReaderPreferences(siteId, mediaId),
                observeSiteReaderPreferences(siteId),
                observeGlobalReaderPreferences(),
            ) { bookOverride, siteOverride, globalDefault ->
                bookOverride ?: siteOverride?.copy(mediaId = mediaId) ?: globalDefault.copy(siteId = siteId, mediaId = mediaId)
            }
        }

    suspend fun getEffectiveReaderPreferences(siteId: SiteId, mediaId: String): ReaderPreferences {
        val row = transactionRunner.read(
            Select.EffectiveReader, siteId.value, mediaId, siteId.value, native = { reader(it) },
        ) { checkNotNull(readerPreferencesDao).getEffective(siteId.value, mediaId) }
        val preferences = row?.toDomain() ?: ReaderPreferences()
        return if (row?.siteId == siteId.value && row.mediaId == mediaId) {
            preferences
        } else {
            preferences.copy(siteId = siteId, mediaId = mediaId)
        }
    }

    suspend fun saveReaderPreferences(preferences: ReaderPreferences) {
        val row = preferences.toEntity()
        transactionRunner.write(Change.SaveReader, *row.arguments()) ?: checkNotNull(readerPreferencesDao).upsert(row)
    }

    suspend fun resetBookReaderPreferences(siteId: SiteId, mediaId: String) {
        transactionRunner.write(Change.DeleteReader, siteId.value, mediaId) ?: checkNotNull(readerPreferencesDao).delete(siteId.value, mediaId)
    }

    suspend fun resetSiteReaderPreferences(siteId: SiteId) {
        resetBookReaderPreferences(siteId, ReaderPreferencesEntity.SITE_DEFAULT_MEDIA_ID)
    }
}
