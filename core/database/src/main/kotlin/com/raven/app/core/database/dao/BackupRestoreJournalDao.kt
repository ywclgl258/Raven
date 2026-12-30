package com.raven.app.core.database.dao

import com.raven.app.core.database.entity.BackupRestoreJournalEntity
import kotlinx.coroutines.flow.Flow

/**
 * Access to the single-row backup restore journal. Every mutation here is meant to run inside the
 * same database transaction as the library-row replacement (see [com.raven.app.core.database.repository.BackupDataRepository]).
 */
interface BackupRestoreJournalDao {
    suspend fun get(): BackupRestoreJournalEntity?

    fun observeRestoreId(): Flow<String?>

    suspend fun put(entry: BackupRestoreJournalEntity)

    suspend fun clear(restoreId: String)
}
