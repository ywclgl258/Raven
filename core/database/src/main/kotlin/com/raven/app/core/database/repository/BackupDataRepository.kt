package com.raven.app.core.database.repository

import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.dao.BackupRestoreJournalDao
import com.raven.app.core.database.dao.BlockedTermDao
import com.raven.app.core.database.dao.FavoriteDao
import com.raven.app.core.database.dao.ImageFavoriteDao
import com.raven.app.core.database.dao.NovelAnnotationDao
import com.raven.app.core.database.dao.PageBookmarkDao
import com.raven.app.core.database.dao.PlaybackPreferencesDao
import com.raven.app.core.database.dao.ReaderPreferencesDao
import com.raven.app.core.database.dao.ReadingProgressDao
import com.raven.app.core.database.dao.ReadingSessionDao
import com.raven.app.core.database.dao.SavedSearchDao
import com.raven.app.core.database.dao.SearchHistoryDao
import com.raven.app.core.database.dao.ShelfDao
import com.raven.app.core.database.dao.ShelfItemDao
import com.raven.app.core.database.dao.SmartShelfDao
import com.raven.app.core.database.dao.TagSubscriptionDao
import com.raven.app.core.database.dao.SeriesFollowDao
import com.raven.app.core.database.dao.TagTranslationDao
import com.raven.app.core.database.dao.TimeBookmarkDao
import com.raven.app.core.database.dao.UpdateInboxDao
import com.raven.app.core.database.dao.WatchProgressDao
import com.raven.app.core.database.datastore.SettingsDataStore
import com.raven.app.core.database.domain.BackupMerger
import com.raven.app.core.database.model.BackupSummary
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.RavenBackupPayload
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

 /**
 * Raised when the Room transaction committed but the follow-up Preferences DataStore commit of
 * restore settings failed. The settings journal survives and is replayed on the next startup,
 * export, or restore, so the restore completes without user action.
 */
class BackupPartialRestoreException(
    message: String,
    val dataRestored: Boolean,
    val settingsCommitted: Boolean,
    cause: Throwable? = null,
) : IllegalStateException(message, cause)


/**
 * Exports [RavenBackupPayload] snapshots and atomically merges/applies incoming backups
 * inside a single Room transaction per `ARCHITECTURE.md` §7.2.
 *
 * Strictly excludes credentials, cookies, tokens, encryption keys, download directories,
 * and media files.
 */
class BackupDataRepository(
    private val watchProgressDao: WatchProgressDao,
    private val readingProgressDao: ReadingProgressDao,
    private val favoriteDao: FavoriteDao,
    private val shelfDao: ShelfDao,
    private val shelfItemDao: ShelfItemDao,
    private val smartShelfDao: SmartShelfDao,
    private val pageBookmarkDao: PageBookmarkDao,
    private val timeBookmarkDao: TimeBookmarkDao,
    private val imageFavoriteDao: ImageFavoriteDao,
    private val tagSubscriptionDao: TagSubscriptionDao,
    private val seriesFollowDao: SeriesFollowDao? = null,
    private val savedSearchDao: SavedSearchDao,
    private val updateInboxDao: UpdateInboxDao,
    private val blockedTermDao: BlockedTermDao,
    private val searchHistoryDao: SearchHistoryDao,
    private val playbackPreferencesDao: PlaybackPreferencesDao,
    private val readerPreferencesDao: ReaderPreferencesDao,
    private val settingsDataStore: SettingsDataStore,
    private val transactionRunner: DatabaseTransactionRunner,
    private val clock: () -> Long = System::currentTimeMillis,
    private val tagTranslationDao: TagTranslationDao? = null,
    private val tagDictionaryRepository: TagDictionaryRepository? = null,
    private val backupRestoreJournalDao: BackupRestoreJournalDao? = null,
    private val privateLibrary: PrivateLibraryAccess? = null,
    private val novelAnnotationDao: NovelAnnotationDao? = null,
    private val readingSessionDao: ReadingSessionDao? = null,
) {
    private val backupMutex = Mutex()

    private val snapshotReader = BackupSnapshotReader(
        watchProgressDao, readingProgressDao, favoriteDao, shelfDao, shelfItemDao, smartShelfDao,
        pageBookmarkDao, timeBookmarkDao, imageFavoriteDao, tagSubscriptionDao, seriesFollowDao,
        savedSearchDao, updateInboxDao, blockedTermDao, searchHistoryDao, playbackPreferencesDao,
        readerPreferencesDao, tagTranslationDao, novelAnnotationDao, readingSessionDao,
    )

    private val payloadWriter = BackupPayloadWriter(
        watchProgressDao, readingProgressDao, favoriteDao, shelfDao, shelfItemDao, smartShelfDao,
        pageBookmarkDao, timeBookmarkDao, imageFavoriteDao, tagSubscriptionDao, seriesFollowDao,
        savedSearchDao, updateInboxDao, blockedTermDao, searchHistoryDao, playbackPreferencesDao,
        readerPreferencesDao, tagTranslationDao, novelAnnotationDao, readingSessionDao,
    )

    private val journalStore = BackupRestoreJournalStore(backupRestoreJournalDao)

    fun summarize(payload: RavenBackupPayload): BackupSummary = BackupMerger.summarize(payload)

    suspend fun exportPayload(appVersion: String = ""): RavenBackupPayload =
        checkNotNull(exportSnapshot(appVersion, skipLockedPrivateData = false))

    /** Automatic uploads wait for a full snapshot so a lock cannot replace an existing full backup. */
    suspend fun exportPayloadForAutomaticSync(appVersion: String): RavenBackupPayload? =
        exportSnapshot(appVersion, skipLockedPrivateData = true)

    private suspend fun exportSnapshot(
        appVersion: String,
        skipLockedPrivateData: Boolean,
    ): RavenBackupPayload? = backupMutex.withLock {
        // A restore interrupted between its Room commit and its settings write must be finished
        // first, otherwise the exported payload would pair new data with stale settings.
        recoverPendingSettingsLocked()
        val session = privateLibrary?.session?.value
        val now = clock()
        val (appSettings, portableSettings) = settingsDataStore.readPortableSettingsSnapshot()
        val (snapshot, persistedPolicy) = transactionRunner {
            val snapshot = snapshotReader.readLocalSnapshot(
                appVersion = appVersion,
                now = now,
                siteLanguages = appSettings.siteLanguages,
                portableSettings = portableSettings,
            )
            snapshot to privateLibrary?.readPersistedPolicy(appSettings.hiddenSiteIds)
        }
        val raw = snapshot.toPortableExport()
        val policy = if (privateLibrary != null && persistedPolicy != null && session != null) {
            val latestHiddenSites = settingsDataStore.readPersistedSettings().hiddenSiteIds
            privateLibrary.authorize(
                persistedPolicy.copy(hiddenSiteIds = persistedPolicy.hiddenSiteIds + latestHiddenSites),
                session,
            )
        } else null
        check(policy?.restoring != true) { "片库隐私设置正在恢复，请稍后重试备份" }
        val lockedPolicy = policy?.takeIf { it.hasPrivateData && !it.revealPrivate }
        if (skipLockedPrivateData && lockedPolicy != null) return@withLock null
        raw.filterForExport(lockedPolicy)
    }

    /**
     * Serializes backup import/export so Room and DataStore snapshots cannot cross operation
     * generations.
     *
     * Commit protocol (Room and Preferences DataStore cannot share a transaction):
     * 1. One Room transaction merges, replaces every library row, **and** writes
     *    `BackupRestoreJournalEntity` holding the settings that still have to reach DataStore.
     *    The journal is therefore atomic with the data: a crash before commit leaves neither, a
     *    crash after commit always leaves both.
     * 2. DataStore applies the snapshot and records its restore ID in one write.
     * 3. The runtime dictionary is refreshed, then the matching journal row is deleted.
     * Replaying the same ID preserves any user settings edited after step 2.
     */
    suspend fun applyBackup(
        incoming: RavenBackupPayload,
        appVersion: String = "",
    ): BackupSummary {
        require(incoming.schemaVersion == RavenBackupPayload.CURRENT_SCHEMA_VERSION) {
            "Unsupported backup schemaVersion: ${incoming.schemaVersion}"
        }
        return backupMutex.withLock {
            // Finish any restore interrupted on a previous run before merging on top of it.
            recoverPendingSettingsLocked()
            val apply = suspend { applyBackupLocked(incoming, appVersion) }
            privateLibrary?.duringRestore(apply) ?: apply()
        }
    }

    private suspend fun applyBackupLocked(
        incoming: RavenBackupPayload,
        appVersion: String,
    ): BackupSummary {
        val now = clock()
        val (appSettings, portableSettings) = settingsDataStore.readPortableSettingsSnapshot()

        val (merged, restoreId) = transactionRunner.runWithoutFtsTriggers {
            val local = snapshotReader.readLocalSnapshot(
                appVersion = appVersion,
                now = now,
                siteLanguages = appSettings.siteLanguages,
                portableSettings = portableSettings,
            )
            val combined = BackupMerger.merge(local = local, incoming = incoming, now = now)
            payloadWriter.writePayloadToDatabase(combined)
            combined to journalStore.writeRestoreJournal(combined, now)
        }

        completeRestore(restoreId, reportPartialRestore = true) { merged.settings to merged.siteLanguages }
        return BackupMerger.summarize(merged)
    }

    /** Replays a committed Room restore before startup, export or the next restore. */
    suspend fun recoverPendingSettings(): Boolean = backupMutex.withLock { recoverPendingSettingsLocked() }

    private suspend fun recoverPendingSettingsLocked(): Boolean {
        val journal = backupRestoreJournalDao?.get() ?: return false
        val replay = suspend { completeRestore(journal.restoreId) { journalStore.toSettingsSnapshot(journal) } }
        privateLibrary?.duringRestore(replay) ?: replay()
        return true
    }

    private suspend fun completeRestore(
        restoreId: String?,
        reportPartialRestore: Boolean = false,
        snapshot: () -> Pair<Map<String, String>, Map<SiteId, ComicLanguage>>,
    ) {
        var settingsCommitted = false
        try {
            settingsDataStore.commitBackupSettings(restoreId, snapshot)
            settingsCommitted = true
            tagDictionaryRepository?.hydrateCustomLayer()
            if (restoreId != null) backupRestoreJournalDao?.clear(restoreId)
        } catch (ce: CancellationException) {
            throw ce
        } catch (failure: Exception) {
            if (!reportPartialRestore) throw failure
            throw BackupPartialRestoreException(
                message = if (settingsCommitted) "本地数据和设置已恢复，剩余步骤将在下次启动时自动补齐"
                else "本地数据已恢复，设置将在下次启动时自动补齐",
                dataRestored = true,
                settingsCommitted = settingsCommitted,
                cause = failure,
            )
        }
    }
}
