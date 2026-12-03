package com.raven.app.core.database.repository

import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.PrivateLibraryVisibility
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
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.ImageFavorite
import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.model.PageBookmark
import com.raven.app.core.model.RavenBackupPayload
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.ShelfItem
import com.raven.app.core.model.SmartShelf
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagTranslationSource
import com.raven.app.core.model.TimeBookmark
import com.raven.app.core.model.WatchProgress
import com.raven.app.core.model.ReadingProgress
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
        val visible = if (policy != null && policy.hasPrivateData && !policy.revealPrivate) {
            if (skipLockedPrivateData) return@withLock null
            raw.redactForLockedPrivateSpace(policy)
        } else {
            raw
        }
        visible.copy(savedSearches = visible.savedSearches.filter { it.query.length <= BACKUP_SEARCH_QUERY_MAX_LENGTH })
    }

    private fun RavenBackupPayload.redactForLockedPrivateSpace(
        policy: PrivateLibraryVisibility,
    ): RavenBackupPayload {
        fun allowsWork(siteId: SiteId, mediaId: String, seriesId: String? = null): Boolean =
            policy.allowsMedia(siteId, mediaId) && (seriesId.isNullOrBlank() || policy.allowsMedia(siteId, seriesId))

        fun allowsSmartShelf(shelf: SmartShelf): Boolean {
            val singleSite = shelf.siteIdFilter
            if (singleSite != null && !policy.allowsSite(singleSite)) return false
            return shelf.filterSpec.siteIds.none { raw -> !policy.allowsSite(SiteId.of(raw)) }
        }

        val redactedSettings = buildMap {
            for ((key, value) in settings) {
                when (key) {
                    SettingsDataStore.KEY_HIDDEN_SITE_IDS -> Unit
                    SettingsDataStore.KEY_ACTIVE_SITE_ID,
                    SettingsDataStore.KEY_STARTUP_DEFAULT_SITE_ID -> {
                        if (value.isBlank() || policy.allowsSite(SiteId.of(value))) put(key, value)
                    }
                    SettingsDataStore.KEY_PINNED_SITE_IDS,
                    SettingsDataStore.KEY_CROSS_SEARCH_SITE_IDS,
                    SettingsDataStore.KEY_INCOGNITO_SITE_IDS -> {
                        val visible = SettingsDataStore.decodeSiteIdList(value).filter { policy.allowsSite(it) }
                        if (key != SettingsDataStore.KEY_INCOGNITO_SITE_IDS || visible.isNotEmpty()) {
                            put(key, SettingsDataStore.encodeSiteIdList(visible))
                        }
                    }
                    else -> put(key, value)
                }
            }
        }
        val visibleShelves = shelves.filter { !it.isHidden && policy.allowsShelf(it.id) }
        val visibleShelfIds = visibleShelves.mapTo(hashSetOf()) { it.id }
        val visibleItems = shelfItems.filter { it.shelfId in visibleShelfIds && policy.allowsMedia(it.siteId, it.mediaId) }
        val hiddenSearchIds = savedSearches.filter { search ->
            search.siteIds.any { !policy.allowsSite(it) }
        }.mapTo(hashSetOf()) { it.id }
        return copy(
            watchProgress = watchProgress.filter { policy.allowsMedia(it.siteId, it.mediaId) },
            readingProgress = readingProgress.filter { allowsWork(it.siteId, it.mediaId, it.seriesId) },
            favorites = favorites.filter { policy.allowsMedia(it.siteId, it.targetId) },
            shelves = BackupMerger.retainValidCovers(visibleShelves, visibleItems),
            shelfItems = visibleItems,
            smartShelves = smartShelves.filter(::allowsSmartShelf),
            pageBookmarks = pageBookmarks.filter { policy.allowsMedia(it.siteId, it.mediaId) },
            timeBookmarks = timeBookmarks.filter { policy.allowsMedia(it.siteId, it.mediaId) },
            imageFavorites = imageFavorites.filter { policy.allowsMedia(it.siteId, it.mediaId) },
            tagSubscriptions = tagSubscriptions.filter { policy.allowsSite(it.siteId) },
            seriesFollows = seriesFollows.filter { policy.allowsMedia(it.siteId, it.seriesId) },
            savedSearches = savedSearches.filterNot { it.id in hiddenSearchIds }.map { search ->
                search.copy(
                    filters = search.filters.copy(siteLanguages = search.filters.siteLanguages.filterKeys(policy::allowsSite)),
                    baselinedSiteIds = search.baselinedSiteIds.filter(policy::allowsSite),
                )
            },
            updateInbox = updateInbox.filter { entry ->
                if (!policy.allowsMedia(entry.item.siteId, entry.item.id)) return@filter false
                val sourceSite = entry.sourceId.substringBefore(':', "").takeIf(String::isNotBlank)?.let(SiteId::of)
                when (entry.sourceKind) {
                    InboxSourceKind.SAVED_SEARCH -> entry.sourceId !in hiddenSearchIds
                    InboxSourceKind.TAG_SUBSCRIPTION -> sourceSite == null || policy.allowsSite(sourceSite)
                    InboxSourceKind.SERIES_FOLLOW ->
                        sourceSite == null || policy.allowsMedia(sourceSite, entry.sourceId.substringAfter(':'))
                }
            },
            blockedTerms = blockedTerms.filter { term -> policy.allowsSite(term.siteId) },
            searchHistory = searchHistory.filter { policy.allowsSite(it.siteId) },
            playbackPreferences = playbackPreferences.filter { pref ->
                val site = pref.siteId
                site == null || policy.allowsSite(site)
            },
            readerPreferences = readerPreferences.filter { pref ->
                val site = pref.siteId
                val media = pref.mediaId
                site == null || (policy.allowsSite(site) && (media == null || policy.allowsMedia(site, media)))
            },
            siteLanguages = siteLanguages.filterKeys { policy.allowsSite(it) },
            settings = redactedSettings,
        )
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

    /**
     * Produces the wire-safe copy of a local snapshot: device-local file paths are removed and
     * nothing else changes. Applied only on the export path ([exportPayload]) so that
     * [applyBackup]'s merge input keeps the real on-device URIs.
     */
    private fun RavenBackupPayload.toPortableExport(): RavenBackupPayload = copy(
        // The backup format has a fixed query limit. Keep oversized queries intact on this device.
        searchHistory = searchHistory.filter { it.query.length <= BACKUP_SEARCH_QUERY_MAX_LENGTH },
        imageFavorites = imageFavorites.map { it.stripLocalDiskPath() },
        pageBookmarks = pageBookmarks.map { it.stripLocalCoverPath() },
        shelfItems = shelfItems.map { it.stripLocalCoverPath() },
        favorites = favorites.map { it.stripLocalCoverPath() },
        watchProgress = watchProgress.map { it.stripLocalCoverPath() },
        readingProgress = readingProgress.map { it.stripLocalCoverPath() },
        timeBookmarks = timeBookmarks.map { it.stripLocalCoverPath() },
        updateInbox = updateInbox.map { entry ->
            val item = entry.item
            if (item.siteId.isLocal && item.coverUrl.isNotBlank() && !UrlSanitizer.isHttpsUrl(item.coverUrl)) {
                entry.copy(item = item.copy(coverUrl = ""))
            } else {
                entry
            }
        },
        customTagTranslations = customTagTranslations.map {
            it.copy(
                namespace = it.namespace.take(RavenBackupPayload.MAX_TAG_NAMESPACE_LENGTH),
                rawSlug = it.rawSlug.take(RavenBackupPayload.MAX_TAG_SLUG_LENGTH),
                chineseName = it.chineseName.take(RavenBackupPayload.MAX_TAG_CHINESE_NAME_LENGTH),
                intro = it.intro.take(RavenBackupPayload.MAX_TAG_INTRO_LENGTH),
            )
        },
    )

    private fun ImageFavorite.stripLocalDiskPath(): ImageFavorite {
        if (!siteId.isLocal) return this
        val stripped = if (imageUrl.isNotBlank() && !UrlSanitizer.isHttpsUrl(imageUrl)) {
            ""
        } else {
            imageUrl
        }
        return if (stripped == imageUrl) this else copy(imageUrl = stripped)
    }

    // Local comics imported from device files can carry `file://` thumbnails. Portable backups
    // must not leak absolute storage paths, so every exported cover for a local source is scrubbed.
    private fun PageBookmark.stripLocalCoverPath(): PageBookmark {
        if (!siteId.isLocal || coverUrl.isBlank() || UrlSanitizer.isHttpsUrl(coverUrl)) return this
        return copy(coverUrl = "")
    }

    private fun ShelfItem.stripLocalCoverPath(): ShelfItem {
        if (!siteId.isLocal || coverUrl.isBlank() || UrlSanitizer.isHttpsUrl(coverUrl)) return this
        return copy(coverUrl = "")
    }

    private fun FavoriteItem.stripLocalCoverPath(): FavoriteItem {
        if (!siteId.isLocal || coverUrl.isBlank() || UrlSanitizer.isHttpsUrl(coverUrl)) return this
        return copy(coverUrl = "")
    }

    private fun WatchProgress.stripLocalCoverPath(): WatchProgress {
        if (!siteId.isLocal || coverUrl.isBlank() || UrlSanitizer.isHttpsUrl(coverUrl)) return this
        return copy(coverUrl = "")
    }

    private fun ReadingProgress.stripLocalCoverPath(): ReadingProgress {
        if (!siteId.isLocal || coverUrl.isBlank() || UrlSanitizer.isHttpsUrl(coverUrl)) return this
        return copy(coverUrl = "")
    }

    private fun TimeBookmark.stripLocalCoverPath(): TimeBookmark {
        if (!siteId.isLocal || coverUrl.isBlank() || UrlSanitizer.isHttpsUrl(coverUrl)) return this
        return copy(coverUrl = "")
    }

    companion object {
        /** Lenient decoder for the journal blobs written by this class only. */
        private val JOURNAL_JSON_ENCODER: Json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
    }
}
