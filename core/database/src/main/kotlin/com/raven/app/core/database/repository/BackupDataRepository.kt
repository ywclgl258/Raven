package com.raven.app.core.database.repository

import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.RavenDatabase
import com.raven.app.core.database.dao.BackupRestoreJournalDao
import com.raven.app.core.database.dao.BlockedTermDao
import com.raven.app.core.database.dao.FavoriteDao
import com.raven.app.core.database.dao.ImageFavoriteDao
import com.raven.app.core.database.dao.PageBookmarkDao
import com.raven.app.core.database.dao.PlaybackPreferencesDao
import com.raven.app.core.database.dao.ReaderPreferencesDao
import com.raven.app.core.database.dao.ReadingProgressDao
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
import com.raven.app.core.database.entity.BackupRestoreJournalEntity
import com.raven.app.core.database.domain.BackupMerger
import com.raven.app.core.database.mapper.toDomain
import com.raven.app.core.database.mapper.toEntity
import com.raven.app.core.database.model.BackupSummary
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.RavenBackupPayload
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagTranslationSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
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
) {
    private val backupMutex = Mutex()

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
            val snapshot = readLocalSnapshot(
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
     *    [BackupRestoreJournalEntity] holding the settings that still have to reach DataStore.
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
            val local = readLocalSnapshot(
                appVersion = appVersion,
                now = now,
                siteLanguages = appSettings.siteLanguages,
                portableSettings = portableSettings,
            )
            val combined = BackupMerger.merge(local = local, incoming = incoming, now = now)
            writePayloadToDatabase(combined)
            combined to writeRestoreJournal(combined, now)
        }

        completeRestore(restoreId, reportPartialRestore = true) { merged.settings to merged.siteLanguages }
        return BackupMerger.summarize(merged)
    }

    /** Replays a committed Room restore before startup, export or the next restore. */
    suspend fun recoverPendingSettings(): Boolean = backupMutex.withLock { recoverPendingSettingsLocked() }

    private suspend fun recoverPendingSettingsLocked(): Boolean {
        val journal = backupRestoreJournalDao?.get() ?: return false
        val replay = suspend { completeRestore(journal.restoreId) { journal.toSettingsSnapshot() } }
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

    private suspend fun writeRestoreJournal(payload: RavenBackupPayload, now: Long): String? {
        val dao = backupRestoreJournalDao ?: return null
        val restoreId = java.util.UUID.randomUUID().toString()
        dao.put(
            BackupRestoreJournalEntity(
                restoreId = restoreId,
                createdAt = now,
                settingsJson = JOURNAL_JSON_ENCODER.encodeToString(
                    MapSerializer(String.serializer(), String.serializer()),
                    payload.settings,
                ),
                siteLanguagesJson = JOURNAL_JSON_ENCODER.encodeToString(
                    MapSerializer(String.serializer(), String.serializer()),
                    payload.siteLanguages.entries.associate { (siteId, language) -> siteId.value to language.name },
                ),
            ),
        )
        return restoreId
    }


    private fun BackupRestoreJournalEntity.toSettingsSnapshot(): Pair<Map<String, String>, Map<SiteId, ComicLanguage>> {
        val settings = JOURNAL_JSON_ENCODER.decodeFromString(
            MapSerializer(String.serializer(), String.serializer()),
            settingsJson,
        )
        val languagesMap: Map<String, String> = JOURNAL_JSON_ENCODER.decodeFromString(
            MapSerializer(String.serializer(), String.serializer()),
            siteLanguagesJson,
        )
        val languages = languagesMap.mapNotNull { (rawSite, rawLanguage) ->
            val language = ComicLanguage.entries.firstOrNull { it.name == rawLanguage } ?: return@mapNotNull null
            SiteId.of(rawSite) to language
        }.toMap()
        return settings to languages
    }

    private suspend fun readLocalSnapshot(
        appVersion: String,
        now: Long,
        siteLanguages: Map<SiteId, ComicLanguage>,
        portableSettings: Map<String, String>,
    ): RavenBackupPayload {
        val shelves = shelfDao.getAll().map { it.toDomain() }.let { existing ->
            if (existing.any { it.id == Shelf.WATCH_LATER_ID }) {
                existing
            } else {
                listOf(
                    Shelf(
                        id = Shelf.WATCH_LATER_ID,
                        name = RavenDatabase.DEFAULT_WATCH_LATER_NAME,
                        isSystem = true,
                        createdAt = now,
                        modifiedAt = now,
                    ),
                ) + existing
            }
        }
        // Local rows keep their on-device URI while inside the merge pipeline; only the exported
        // copy is scrubbed (see [toPortableExport]). Stripping here used to feed a scrubbed
        // snapshot back into the merge and permanently drop local preview paths.
        val imageFavorites = imageFavoriteDao.getAll().map { it.toDomain() }
        return RavenBackupPayload(
            schemaVersion = RavenBackupPayload.CURRENT_SCHEMA_VERSION,
            exportedAt = now,
            appVersion = appVersion,
            watchProgress = watchProgressDao.getAll().map { it.toDomain() },
            readingProgress = readingProgressDao.getAll().map { it.toDomain() },
            favorites = favoriteDao.getAll().map { it.toDomain() },
            shelves = shelves,
            shelfItems = shelfItemDao.getAll().map { it.toDomain() },
            smartShelves = smartShelfDao.getAll().map { it.toDomain() },
            pageBookmarks = pageBookmarkDao.getAll().map { it.toDomain() },
            timeBookmarks = timeBookmarkDao.getAll().map { it.toDomain() },
            imageFavorites = imageFavorites,
            tagSubscriptions = tagSubscriptionDao.getAll().map { it.toDomain() },
            seriesFollows = seriesFollowDao?.getAll()?.map { it.toDomain() }.orEmpty(),
            savedSearches = savedSearchDao.getAll().map { it.toDomain() },
            updateInbox = updateInboxDao.getAll().map { it.toDomain() },
            blockedTerms = blockedTermDao.getAll().map { it.toDomain() },
            searchHistory = searchHistoryDao.getAll().map { it.toDomain() },
            playbackPreferences = playbackPreferencesDao.getAll().map { it.toDomain() },
            readerPreferences = readerPreferencesDao.getAll().map { it.toDomain() },
            siteLanguages = siteLanguages,
            settings = portableSettings,
            customTagTranslations = tagTranslationDao
                ?.getBySource(TagTranslationSource.USER_CUSTOM)
                ?.map { it.toDomain() }
                .orEmpty(),
        )
    }

    private suspend fun writePayloadToDatabase(payload: RavenBackupPayload) {
        watchProgressDao.deleteAll()
        if (payload.watchProgress.isNotEmpty()) {
            watchProgressDao.upsertAll(payload.watchProgress.map { it.toEntity() })
        }

        readingProgressDao.deleteAll()
        if (payload.readingProgress.isNotEmpty()) {
            readingProgressDao.upsertAll(payload.readingProgress.map { it.toEntity() })
        }

        favoriteDao.deleteAll()
        if (payload.favorites.isNotEmpty()) {
            favoriteDao.upsertAll(payload.favorites.map { it.toEntity() })
        }

        // Delete children before parents and insert parents before children to satisfy FK constraints.
        shelfItemDao.deleteAll()
        shelfDao.deleteAll()
        if (payload.shelves.isNotEmpty()) {
            shelfDao.upsertAll(payload.shelves.map { it.toEntity() })
        }
        if (payload.shelfItems.isNotEmpty()) {
            shelfItemDao.upsertAll(payload.shelfItems.map { it.toEntity() })
        }

        smartShelfDao.deleteAll()
        if (payload.smartShelves.isNotEmpty()) {
            smartShelfDao.upsertAll(payload.smartShelves.map { it.toEntity() })
        }

        pageBookmarkDao.deleteAll()
        if (payload.pageBookmarks.isNotEmpty()) {
            pageBookmarkDao.upsertAll(payload.pageBookmarks.map { it.toEntity() })
        }

        timeBookmarkDao.deleteAll()
        if (payload.timeBookmarks.isNotEmpty()) {
            timeBookmarkDao.upsertAll(payload.timeBookmarks.map { it.toEntity() })
        }

        imageFavoriteDao.deleteAll()
        if (payload.imageFavorites.isNotEmpty()) {
            imageFavoriteDao.upsertAll(payload.imageFavorites.map { it.toEntity() })
        }

        tagSubscriptionDao.deleteAll()
        if (payload.tagSubscriptions.isNotEmpty()) {
            tagSubscriptionDao.upsertAll(payload.tagSubscriptions.map { it.toEntity() })
        }

        seriesFollowDao?.deleteAll()
        if (seriesFollowDao != null && payload.seriesFollows.isNotEmpty()) {
            seriesFollowDao.upsertAll(payload.seriesFollows.map { it.toEntity() })
        }

        savedSearchDao.deleteAll()
        if (payload.savedSearches.isNotEmpty()) {
            savedSearchDao.upsertAll(payload.savedSearches.map { it.toEntity() })
        }

        updateInboxDao.deleteAll()
        if (payload.updateInbox.isNotEmpty()) {
            updateInboxDao.upsertAll(payload.updateInbox.map { it.toEntity() })
        }

        blockedTermDao.deleteAll()
        if (payload.blockedTerms.isNotEmpty()) {
            blockedTermDao.upsertAll(payload.blockedTerms.map { it.toEntity() })
        }

        searchHistoryDao.deleteAll()
        if (payload.searchHistory.isNotEmpty()) {
            searchHistoryDao.upsertAll(payload.searchHistory.map { it.toEntity() })
        }

        playbackPreferencesDao.deleteAll()
        if (payload.playbackPreferences.isNotEmpty()) {
            playbackPreferencesDao.upsertAll(payload.playbackPreferences.map { it.toEntity() })
        }

        readerPreferencesDao.deleteAll()
        if (payload.readerPreferences.isNotEmpty()) {
            readerPreferencesDao.upsertAll(payload.readerPreferences.map { it.toEntity() })
        }

        tagTranslationDao?.let { dao ->
            dao.deleteBySource(TagTranslationSource.USER_CUSTOM)
            if (payload.customTagTranslations.isNotEmpty()) {
                payload.customTagTranslations
                    .map { it.copy(source = TagTranslationSource.USER_CUSTOM).toEntity() }
                    .chunked(150)
                    .forEach { chunk -> dao.upsertAll(chunk) }
            }
        }
    }

    companion object {
        /** Lenient decoder for the journal blobs written by this class only. */
        private val JOURNAL_JSON_ENCODER: Json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
    }
}
