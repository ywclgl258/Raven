package com.raven.app.core.database.entity

/**
 * Single-row journal binding a committed backup restore to the settings snapshot that still has
 * to reach Preferences DataStore.
 *
 * The library and preferences use separate stores, so a restore writes this row **inside
 * the same library transaction that replaces the library rows**. That makes the two inseparable:
 * - process dies before the transaction commits -> neither the library rows nor the journal exist;
 * - process dies after it commits -> the journal exists together with the new data and is replayed
 *   on the next start, export, or restore.
 *
 * The row is deleted after DataStore records this restore ID along with the settings and the
 * runtime dictionary is refreshed. Recovery skips settings whose ID DataStore already recorded.
 */
data class BackupRestoreJournalEntity(
    /** Always [SINGLETON_ID]; kept as a primary key so the journal can never hold two restores. */
    val id: Int = SINGLETON_ID,
    val restoreId: String,
    val createdAt: Long,
    /** Portable settings map serialized as JSON (`Map<String, String>`). */
    val settingsJson: String,
    /** `siteId -> ComicLanguage.name` serialized as JSON. */
    val siteLanguagesJson: String,
) {
    companion object {
        const val SINGLETON_ID: Int = 1
        const val TABLE_NAME: String = "backup_restore_journal"
    }
}
