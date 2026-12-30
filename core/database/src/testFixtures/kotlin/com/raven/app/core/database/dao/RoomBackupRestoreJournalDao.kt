package com.raven.app.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.raven.app.core.database.entity.BackupRestoreJournalEntity
import com.raven.app.core.database.entity.RoomBackupRestoreJournalEntity
import com.raven.app.core.database.entity.toRoomRow
import kotlinx.coroutines.flow.Flow

@Dao
interface RoomBackupRestoreJournalDao : BackupRestoreJournalDao {
    @Query("SELECT * FROM backup_restore_journal WHERE id = 1")
    suspend fun roomGet(): RoomBackupRestoreJournalEntity?

    override suspend fun get(): BackupRestoreJournalEntity? =
        roomGet()?.toRecord()

    @Query("SELECT restore_id FROM backup_restore_journal WHERE id = 1")
    override fun observeRestoreId(): Flow<String?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun roomPut(entry: RoomBackupRestoreJournalEntity)

    override suspend fun put(entry: BackupRestoreJournalEntity) =
        roomPut(entry.toRoomRow())

    @Query("DELETE FROM backup_restore_journal WHERE id = 1 AND restore_id = :restoreId")
    override suspend fun clear(restoreId: String)
}
