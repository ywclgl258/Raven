package com.raven.app.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "backup_restore_journal")
data class RoomBackupRestoreJournalEntity(
    @PrimaryKey @ColumnInfo(name = "id") val id: Int,
    @ColumnInfo(name = "restore_id") val restoreId: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "settings_json") val settingsJson: String,
    @ColumnInfo(name = "site_languages_json") val siteLanguagesJson: String,
) {
    fun toRecord() = BackupRestoreJournalEntity(
        id = id,
        restoreId = restoreId,
        createdAt = createdAt,
        settingsJson = settingsJson,
        siteLanguagesJson = siteLanguagesJson,
    )
}

internal fun BackupRestoreJournalEntity.toRoomRow() = RoomBackupRestoreJournalEntity(
    id = id,
    restoreId = restoreId,
    createdAt = createdAt,
    settingsJson = settingsJson,
    siteLanguagesJson = siteLanguagesJson,
)
