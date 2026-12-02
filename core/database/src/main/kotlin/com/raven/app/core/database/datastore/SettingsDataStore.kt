package com.raven.app.core.database.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.converter.RavenTypeConverters
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.database.model.DownloadViewPreferences
import com.raven.app.core.database.model.ExploreFilterState
import com.raven.app.core.database.model.OfflineAutoCleanupPolicy
import com.raven.app.core.database.model.WebDavAutoSyncState
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.StorageLocation
import com.raven.app.core.model.ThemeMode
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer

/**
 * Preferences DataStore (`raven_settings.preferences_pb`) exposing reactive [Flow] of [AppSettings]
 * and suspend setters for every setting defined in `ARCHITECTURE.md` §6.2.
 */
class SettingsDataStore(
    private val dataStore: DataStore<Preferences>,
) {
    private data class IncognitoPolicy(val global: Boolean, val siteIds: Set<String>) {
        fun appliesTo(siteId: String?): Boolean = global || (siteId != null && siteId in siteIds)
    }

    private val incognitoMutex = Mutex()
    private var canSeedIncognitoFromEmission = true
    @Volatile private var incognitoPolicy: IncognitoPolicy? = null

    // In-memory session overlays active while incognito blocks disk writes for active site / explore filters.
    private val _inMemoryActiveSiteId = MutableStateFlow<SiteId?>(null)
    private val _inMemoryExploreFilters = MutableStateFlow<Map<SiteId, ExploreFilterState>>(emptyMap())

    private val persistedSettings: Flow<AppSettings> = dataStore.data.map { prefs ->
        if (incognitoPolicy == null) hydrateIncognitoPolicy(prefs)
        SettingsPortableBackup.mapPreferences(prefs)
    }

    private fun Flow<AppSettings>.retryTransientIo(): Flow<AppSettings> = retryWhen { cause, attempt ->
        if (cause !is IOException) throw cause
        delay((attempt + 1).coerceAtMost(30L) * 1_000L)
        true
    }

    // Long-lived UI/policy collectors wait and retry instead of crashing or silently completing.
    val settings: Flow<AppSettings> = combine(
        persistedSettings.retryTransientIo(),
        _inMemoryActiveSiteId,
        _inMemoryExploreFilters,
    ) { persisted, sessionActiveSite, sessionFilters ->
        val effectiveActiveSite = if (sessionActiveSite != null && persisted.isIncognitoForSite(sessionActiveSite)) {
            sessionActiveSite
        } else {
            persisted.activeSiteId
        }
        val effectiveFilters = if (sessionFilters.isEmpty()) {
            persisted.siteExploreFilters
        } else {
            val merged = LinkedHashMap(persisted.siteExploreFilters)
            for ((site, filter) in sessionFilters) {
                if (persisted.isIncognitoForSite(site)) {
                    if (filter.isEmpty) merged.remove(site) else merged[site] = filter
                }
            }
            merged
        }
        if (effectiveActiveSite == persisted.activeSiteId && effectiveFilters === persisted.siteExploreFilters) {
            persisted
        } else {
            persisted.copy(
                activeSiteId = effectiveActiveSite,
                siteExploreFilters = effectiveFilters,
            )
        }
    }.distinctUntilChanged()

    // One-shot UI work uses the same non-crashing policy and is cancelled with its caller.
    suspend fun currentSettings(): AppSettings = settings.first()

    // Storage-root selection and backup snapshots must never substitute defaults on an I/O error.
    suspend fun readPersistedSettings(): AppSettings = persistedSettings.first()

    fun isIncognitoForSite(siteId: String? = null): Boolean = incognitoPolicy?.appliesTo(siteId) ?: true

    fun isIncognitoForSite(siteId: SiteId?): Boolean = isIncognitoForSite(siteId?.value)

    suspend fun isIncognitoForSiteAsync(siteId: String? = null): Boolean = try {
        (incognitoPolicy ?: hydrateIncognitoPolicy()).appliesTo(siteId)
    } catch (error: IOException) {
        RavenLog.w("SettingsDataStore", "Unable to read incognito policy; skipping persistence", error)
        true
    }

    private suspend fun hydrateIncognitoPolicy(observed: Preferences? = null): IncognitoPolicy = incognitoMutex.withLock {
        incognitoPolicy ?: run {
            val snapshot = observed?.takeIf { canSeedIncognitoFromEmission } ?: dataStore.data.first()
            snapshot.incognitoPolicy().also { incognitoPolicy = it }
        }
    }

    suspend fun setActiveSiteId(siteId: SiteId) {
        if (isIncognitoForSiteAsync(siteId.value)) {
            _inMemoryActiveSiteId.value = siteId
            return
        }
        _inMemoryActiveSiteId.value = null
        dataStore.edit { prefs ->
            if (!prefs.incognitoPolicy().appliesTo(siteId.value)) prefs[Keys.ACTIVE_SITE_ID] = siteId.value
        }
    }

    suspend fun recordSiteOpen(siteId: SiteId) {
        if (isIncognitoForSiteAsync(siteId.value)) return
        dataStore.edit { prefs ->
            incrementSiteOpenIfAllowed(prefs, siteId)
        }
    }

    suspend fun selectActiveSiteAndRecordOpen(siteId: SiteId) {
        if (isIncognitoForSiteAsync(siteId.value)) {
            _inMemoryActiveSiteId.value = siteId
            return
        }
        _inMemoryActiveSiteId.value = null
        dataStore.edit { prefs ->
            if (prefs.incognitoPolicy().appliesTo(siteId.value)) return@edit
            prefs[Keys.ACTIVE_SITE_ID] = siteId.value
            incrementSiteOpenIfAllowed(prefs, siteId)
        }
    }

    suspend fun recordSectionOpen(siteId: SiteId, sectionId: String) {
        if (isIncognitoForSiteAsync(siteId.value)) return
        val cleanSection = sectionId.trim()
        if (cleanSection.isEmpty() || cleanSection.equals("chapters", ignoreCase = true)) return
        dataStore.edit { prefs ->
            incrementSectionOpenIfAllowed(prefs, siteId, cleanSection)
        }
    }

    suspend fun setSiteExploreFilterAndRecordSection(
        siteId: SiteId,
        filter: ExploreFilterState?,
        recordedSectionId: String?,
    ) {
        if (isIncognitoForSiteAsync(siteId.value)) {
            _inMemoryExploreFilters.update { current ->
                current + (siteId to (filter ?: ExploreFilterState()))
            }
            return
        }
        _inMemoryExploreFilters.update { it - siteId }
        val cleanSection = recordedSectionId?.trim()
            ?.takeIf { it.isNotEmpty() && !it.equals("chapters", ignoreCase = true) }
        val key = Keys.siteExploreFilter(siteId)
        dataStore.edit { prefs ->
            if (prefs.incognitoPolicy().appliesTo(siteId.value)) return@edit
            if (filter == null || filter.isEmpty) {
                prefs.remove(key)
            } else {
                prefs[key] = json.encodeToString(ExploreFilterState.serializer(), filter)
            }
            if (cleanSection != null) {
                incrementSectionOpenIfAllowed(prefs, siteId, cleanSection)
            }
        }
    }

    suspend fun setStartupDefaultSiteId(siteId: SiteId?) {
        dataStore.edit { prefs ->
            if (siteId == null) {
                prefs.remove(Keys.STARTUP_DEFAULT_SITE_ID)
            } else {
                prefs[Keys.STARTUP_DEFAULT_SITE_ID] = siteId.value
            }
        }
    }

    suspend fun setPinnedSiteIds(siteIds: List<SiteId>) {
        val unique = siteIds.distinct()
        dataStore.edit { prefs ->
            prefs[Keys.PINNED_SITE_IDS] = encodeSiteIdList(unique)
        }
    }

    suspend fun togglePinnedSite(siteId: SiteId): List<SiteId> {
        var result: List<SiteId> = emptyList()
        dataStore.edit { prefs ->
            val current = decodeSiteIdList(prefs[Keys.PINNED_SITE_IDS])
            val next = if (siteId in current) current - siteId else current + siteId
            prefs[Keys.PINNED_SITE_IDS] = encodeSiteIdList(next)
            result = next
        }
        return result
    }

    /** Toggles usage-based ordering for the site switcher. Default is `true`. */
    suspend fun setDynamicSiteSorting(enabled: Boolean) {
        dataStore.edit { prefs -> prefs[Keys.DYNAMIC_SITE_SORTING] = enabled }
    }

    suspend fun setCrossSearchSiteIds(siteIds: List<SiteId>) {
        val unique = siteIds.distinct()
        dataStore.edit { prefs ->
            prefs[Keys.CROSS_SEARCH_SITE_IDS] = encodeSiteIdList(unique)
        }
    }

    suspend fun setSiteLanguage(siteId: SiteId, language: ComicLanguage) {
        val key = Keys.siteLanguage(siteId)
        dataStore.edit { prefs ->
            if (language == ComicLanguage.ALL) {
                prefs.remove(key)
            } else {
                prefs[key] = language.name
            }
        }
    }

    suspend fun setSiteExploreFilter(siteId: SiteId, filter: ExploreFilterState?) {
        if (isIncognitoForSiteAsync(siteId.value)) {
            _inMemoryExploreFilters.update { current ->
                current + (siteId to (filter ?: ExploreFilterState()))
            }
            return
        }
        _inMemoryExploreFilters.update { it - siteId }
        val key = Keys.siteExploreFilter(siteId)
        dataStore.edit { prefs ->
            if (prefs.incognitoPolicy().appliesTo(siteId.value)) return@edit
            if (filter == null || filter.isEmpty) {
                prefs.remove(key)
            } else {
                prefs[key] = json.encodeToString(ExploreFilterState.serializer(), filter)
            }
        }
    }

    suspend fun setTranslateTags(enabled: Boolean) {
        dataStore.edit { prefs -> prefs[Keys.TRANSLATE_TAGS] = enabled }
    }

    suspend fun setAutoFullscreen(enabled: Boolean) {
        dataStore.edit { prefs -> prefs[Keys.AUTO_FULLSCREEN] = enabled }
    }

    suspend fun setPreferredQuality(quality: String) {
        val normalized = quality.trim().ifBlank { AppSettings.DEFAULT_PREFERRED_QUALITY }
        dataStore.edit { prefs -> prefs[Keys.PREFERRED_QUALITY] = normalized }
    }

    suspend fun setDefaultPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(AppSettings.MIN_PLAYBACK_SPEED, AppSettings.MAX_PLAYBACK_SPEED)
        dataStore.edit { prefs -> prefs[Keys.DEFAULT_PLAYBACK_SPEED] = clamped }
    }

    suspend fun setStreamCacheEnabled(enabled: Boolean) {
        dataStore.edit { prefs -> prefs[Keys.STREAM_CACHE_ENABLED] = enabled }
    }

    suspend fun setSeekCacheEnabled(enabled: Boolean) {
        dataStore.edit { prefs -> prefs[Keys.SEEK_CACHE_ENABLED] = enabled }
    }

    suspend fun setOfflineCleanup(policy: OfflineAutoCleanupPolicy) {
        dataStore.edit { prefs -> prefs[Keys.OFFLINE_CLEANUP_DAYS] = policy.days }
    }

    suspend fun setSeriesAutoCacheCount(count: Int) {
        dataStore.edit { prefs -> prefs[Keys.SERIES_AUTO_CACHE_COUNT] = count.coerceIn(1, 5) }
    }

    suspend fun setDownloadUnmeteredOnly(enabled: Boolean) {
        dataStore.edit { prefs -> prefs[Keys.DOWNLOAD_UNMETERED_ONLY] = enabled }
    }

    suspend fun setDownloadSort(sort: String) {
        dataStore.edit { prefs ->
            val current = decodeDownloadView(prefs[Keys.DOWNLOAD_VIEW])
            prefs[Keys.DOWNLOAD_VIEW] = json.encodeToString(
                DownloadViewPreferences.serializer(),
                current.copy(sort = sort),
            )
        }
    }

    suspend fun setDownloadGroupMode(groupMode: String) {
        dataStore.edit { prefs ->
            val current = decodeDownloadView(prefs[Keys.DOWNLOAD_VIEW])
            prefs[Keys.DOWNLOAD_VIEW] = json.encodeToString(
                DownloadViewPreferences.serializer(),
                current.copy(groupMode = groupMode),
            )
        }
    }

    suspend fun setDownloadTagMatchAll(matchAll: Boolean) {
        dataStore.edit { prefs ->
            val current = decodeDownloadView(prefs[Keys.DOWNLOAD_VIEW])
            prefs[Keys.DOWNLOAD_VIEW] = json.encodeToString(
                DownloadViewPreferences.serializer(),
                current.copy(tagMatchAll = matchAll),
            )
        }
    }

    suspend fun setStorageLocation(location: StorageLocation) {
        dataStore.edit { prefs -> prefs[Keys.STORAGE_LOCATION] = location.name }
    }

    suspend fun setPendingStorageLocation(location: StorageLocation?) {
        dataStore.edit { prefs ->
            if (location == null) {
                prefs[Keys.PENDING_STORAGE_LOCATION] = ""
            } else {
                prefs[Keys.PENDING_STORAGE_LOCATION] = location.name
            }
        }
    }

    /**
     * Applies any deferred storage root cleanly on cold start and clears `pending_storage_location`.
     * Returns the newly applied [StorageLocation], or `null` if none was pending.
     */
    suspend fun applyPendingStorageLocation(): StorageLocation? {
        var applied: StorageLocation? = null
        dataStore.edit { prefs ->
            val pending = parseStorageLocationOrNull(prefs[Keys.PENDING_STORAGE_LOCATION])
            if (pending != null) {
                prefs[Keys.STORAGE_LOCATION] = pending.name
                prefs[Keys.PENDING_STORAGE_LOCATION] = ""
                applied = pending
            }
        }
        return applied
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        dataStore.edit { prefs -> prefs[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setDynamicColorEnabled(enabled: Boolean) {
        dataStore.edit { prefs -> prefs[Keys.DYNAMIC_COLOR_ENABLED] = enabled }
    }

    suspend fun setReduceTransparency(enabled: Boolean) {
        dataStore.edit { prefs -> prefs[Keys.REDUCE_TRANSPARENCY] = enabled }
    }

    suspend fun setUiSoundEffectsEnabled(enabled: Boolean) {
        dataStore.edit { prefs -> prefs[Keys.UI_SOUND_EFFECTS_ENABLED] = enabled }
    }

    suspend fun setAutoUpdateCheck(enabled: Boolean) {
        dataStore.edit { prefs -> prefs[Keys.AUTO_UPDATE_CHECK] = enabled }
    }

    suspend fun setSiteSwitchTutorialSeen(seen: Boolean) {
        dataStore.edit { prefs -> prefs[Keys.SITE_SWITCH_TUTORIAL_SEEN] = seen }
    }

    suspend fun setTagDictAutoSync(enabled: Boolean) {
        dataStore.edit { prefs -> prefs[Keys.TAG_DICT_AUTO_SYNC] = enabled }
    }

    suspend fun setTagDictEtag(etag: String) {
        dataStore.edit { prefs -> prefs[Keys.TAG_DICT_ETAG] = etag.trim() }
    }

    suspend fun setTagDictReleaseTag(releaseTag: String) {
        dataStore.edit { prefs -> prefs[Keys.TAG_DICT_RELEASE_TAG] = releaseTag.trim() }
    }

    suspend fun setTagDictUpdatedAt(updatedAt: Long) {
        dataStore.edit { prefs -> prefs[Keys.TAG_DICT_UPDATED_AT] = updatedAt.coerceAtLeast(0L) }
    }

    suspend fun setTagDictSyncState(etag: String, releaseTag: String, updatedAt: Long) {
        dataStore.edit { prefs ->
            prefs[Keys.TAG_DICT_ETAG] = etag.trim()
            prefs[Keys.TAG_DICT_RELEASE_TAG] = releaseTag.trim()
            prefs[Keys.TAG_DICT_UPDATED_AT] = updatedAt.coerceAtLeast(0L)
        }
    }

    suspend fun setBlockTagsGlobally(enabled: Boolean) {
        dataStore.edit { prefs -> prefs[Keys.BLOCK_TAGS_GLOBALLY] = enabled }
    }

    suspend fun setBlockedTermsEnabled(enabled: Boolean) {
        dataStore.edit { prefs -> prefs[Keys.BLOCKED_TERMS_ENABLED] = enabled }
    }

    suspend fun setSubtitleFontScale(scale: Float) {
        val clamped = scale.coerceIn(AppSettings.MIN_SUBTITLE_FONT_SCALE, AppSettings.MAX_SUBTITLE_FONT_SCALE)
        dataStore.edit { prefs -> prefs[Keys.SUBTITLE_FONT_SCALE] = clamped }
    }

    suspend fun setSubtitleBottomMarginFraction(fraction: Float) {
        val clamped = fraction.coerceIn(
            AppSettings.MIN_SUBTITLE_BOTTOM_MARGIN_FRACTION,
            AppSettings.MAX_SUBTITLE_BOTTOM_MARGIN_FRACTION,
        )
        dataStore.edit { prefs -> prefs[Keys.SUBTITLE_BOTTOM_MARGIN_FRACTION] = clamped }
    }

    suspend fun setSubtitleStrokeAlpha(alpha: Float) {
        val clamped = alpha.coerceIn(AppSettings.MIN_SUBTITLE_STROKE_ALPHA, AppSettings.MAX_SUBTITLE_STROKE_ALPHA)
        dataStore.edit { prefs -> prefs[Keys.SUBTITLE_STROKE_ALPHA] = clamped }
    }

    suspend fun setDefaultResizeMode(mode: String) {
        val normalized = mode.trim().uppercase(Locale.ROOT).ifBlank { AppSettings.DEFAULT_RESIZE_MODE }
        dataStore.edit { prefs -> prefs[Keys.DEFAULT_RESIZE_MODE] = normalized }
    }

    suspend fun setVolumeBoostPercent(percent: Int) {
        val clamped = percent.coerceIn(AppSettings.MIN_VOLUME_BOOST_PERCENT, AppSettings.MAX_VOLUME_BOOST_PERCENT)
        dataStore.edit { prefs -> prefs[Keys.VOLUME_BOOST_PERCENT] = clamped }
    }

    suspend fun setSeriesRetentionMaxChapters(maxChapters: Int) {
        dataStore.edit { prefs -> prefs[Keys.SERIES_RETENTION_MAX_CHAPTERS] = maxChapters.coerceAtLeast(0) }
    }

    suspend fun setAutoDeleteReadChapters(enabled: Boolean) {
        dataStore.edit { prefs -> prefs[Keys.AUTO_DELETE_READ_CHAPTERS] = enabled }
    }

    suspend fun setAutoplayVideo(enabled: Boolean) {
        dataStore.edit { prefs -> prefs[Keys.AUTOPLAY_VIDEO] = enabled }
    }

    suspend fun setAutoContinueQueue(enabled: Boolean) {
        dataStore.edit { prefs -> prefs[Keys.AUTO_CONTINUE_QUEUE] = enabled }
    }

    suspend fun setBackgroundAudioPlayback(enabled: Boolean) {
        dataStore.edit { prefs -> prefs[Keys.BACKGROUND_AUDIO_PLAYBACK] = enabled }
    }

    suspend fun setReaderTapZonesEnabled(enabled: Boolean) {
        dataStore.edit { prefs -> prefs[Keys.READER_TAP_ZONES_ENABLED] = enabled }
    }

    suspend fun setReaderShowStatusBar(enabled: Boolean) {
        dataStore.edit { prefs -> prefs[Keys.READER_SHOW_STATUS_BAR] = enabled }
    }

    suspend fun setReaderPrefetchPages(pages: Int) {
        val clamped = pages.coerceIn(AppSettings.MIN_READER_PREFETCH_PAGES, AppSettings.MAX_READER_PREFETCH_PAGES)
        dataStore.edit { prefs -> prefs[Keys.READER_PREFETCH_PAGES] = clamped }
    }

    suspend fun setReaderMemoryBudgetMb(budgetMb: Int) {
        val clamped = budgetMb.coerceIn(AppSettings.MIN_READER_MEMORY_BUDGET_MB, AppSettings.MAX_READER_MEMORY_BUDGET_MB)
        dataStore.edit { prefs -> prefs[Keys.READER_MEMORY_BUDGET_MB] = clamped }
    }

    suspend fun setReaderAutoSplitWidePages(enabled: Boolean) {
        dataStore.edit { prefs -> prefs[Keys.READER_AUTO_SPLIT_WIDE_PAGES] = enabled }
    }

    suspend fun setImageLoadConcurrency(threads: Int) {
        val clamped = threads.coerceIn(AppSettings.MIN_IMAGE_CONCURRENCY, AppSettings.MAX_IMAGE_CONCURRENCY)
        dataStore.edit { prefs -> prefs[Keys.IMAGE_LOAD_CONCURRENCY] = clamped }
    }

    suspend fun setBackgroundSubscriptionSync(enabled: Boolean) {
        dataStore.edit { prefs -> prefs[Keys.BACKGROUND_SUBSCRIPTION_SYNC] = enabled }
    }

    suspend fun setPrivacyScreenSecure(enabled: Boolean) {
        dataStore.edit { prefs -> prefs[Keys.PRIVACY_SCREEN_SECURE] = enabled }
    }

    suspend fun setAppLockEnabled(enabled: Boolean) {
        dataStore.edit { prefs -> prefs[Keys.APP_LOCK_ENABLED] = enabled }
    }

    suspend fun setAppLockTimeoutSeconds(seconds: Int) {
        dataStore.edit { prefs -> prefs[Keys.APP_LOCK_TIMEOUT_SECONDS] = seconds.coerceIn(0, 3600) }
    }

    suspend fun setSiteHidden(siteId: SiteId, hidden: Boolean) {
        val value = SiteId.of(siteId.value).value
        dataStore.edit { prefs ->
            val current = prefs[Keys.HIDDEN_SITE_IDS].orEmpty()
            prefs[Keys.HIDDEN_SITE_IDS] = if (hidden) current + value else current - value
        }
    }

    /** Make imported site markers durable before Room exposes restored media rows. */
    internal suspend fun applyBackupHiddenSites(hiddenSites: Set<SiteId>) {
        if (hiddenSites.isEmpty()) return
        dataStore.edit { prefs -> prefs.mergeHiddenSites(hiddenSites) }
    }

    private fun MutablePreferences.mergeHiddenSites(hiddenSites: Collection<SiteId>) {
        this[Keys.HIDDEN_SITE_IDS] = this[Keys.HIDDEN_SITE_IDS].orEmpty() + hiddenSites.map { it.value }
    }

    suspend fun setIncognitoMode(enabled: Boolean) = updateIncognito(clearActiveSite = !enabled) { prefs ->
        prefs[Keys.INCOGNITO_MODE] = enabled
    }

    suspend fun setIncognitoSiteIds(siteIds: Set<String>) = updateIncognito { prefs ->
        prefs[Keys.INCOGNITO_SITE_IDS] = normalizeIncognitoSites(siteIds)
    }

    suspend fun setSiteIncognito(siteId: SiteId, enabled: Boolean) = setSiteIncognito(siteId.value, enabled)

    suspend fun setSiteIncognito(siteId: String, enabled: Boolean) = updateIncognito { prefs ->
        val value = SiteId.of(siteId).value
        val current = prefs.incognitoPolicy().siteIds
        prefs[Keys.INCOGNITO_SITE_IDS] = if (enabled) current + value else current - value
    }

    private suspend fun updateIncognito(
        clearActiveSite: Boolean = false,
        transform: (MutablePreferences) -> Unit,
    ) = incognitoMutex.withLock {
        // An emission already queued by another collector can predate the write.
        canSeedIncognitoFromEmission = false
        incognitoPolicy = null
        val committed = dataStore.edit { transform(it) }.incognitoPolicy()
        incognitoPolicy = committed
        if (!committed.global) {
            _inMemoryExploreFilters.update { filters -> filters.filterKeys { it.value in committed.siteIds } }
            _inMemoryActiveSiteId.update { active -> active?.takeIf { !clearActiveSite && it.value in committed.siteIds } }
        }
    }

    private fun Preferences.incognitoPolicy() = IncognitoPolicy(
        global = this[Keys.INCOGNITO_MODE] == true,
        siteIds = normalizeIncognitoSites(this[Keys.INCOGNITO_SITE_IDS].orEmpty()),
    )

    suspend fun setWebDavSyncCompleted(epochMs: Long, state: WebDavAutoSyncState) {
        dataStore.edit { prefs ->
            prefs[Keys.WEBDAV_LAST_SYNC_AT] = epochMs.coerceAtLeast(0L)
            prefs[Keys.WEBDAV_AUTO_SYNC_STATE] = json.encodeToString(WebDavAutoSyncState.serializer(), state)
        }
    }

    suspend fun setUpdateNotificationsEnabled(enabled: Boolean) {
        dataStore.edit { prefs -> prefs[Keys.UPDATE_NOTIFICATIONS_ENABLED] = enabled }
    }

    suspend fun setWebDavAutoSyncState(state: WebDavAutoSyncState) {
        dataStore.edit { prefs ->
            prefs[Keys.WEBDAV_AUTO_SYNC_STATE] = json.encodeToString(WebDavAutoSyncState.serializer(), state)
        }
    }

    suspend fun clearWebDavSyncState() {
        dataStore.edit { prefs ->
            prefs.remove(Keys.WEBDAV_LAST_SYNC_AT)
            prefs.remove(Keys.WEBDAV_AUTO_SYNC_STATE)
        }
    }

    /**
     * Atomically marks `site_switch_tutorial_seen = true`.
     * Returns `true` strictly once when transitioning from unseen (`false`) to seen (`true`).
     */
    suspend fun consumeSiteSwitchTutorial(): Boolean {
        var consumed = false
        dataStore.edit { prefs ->
            val alreadySeen = prefs[Keys.SITE_SWITCH_TUTORIAL_SEEN] ?: false
            if (!alreadySeen) {
                prefs[Keys.SITE_SWITCH_TUTORIAL_SEEN] = true
                consumed = true
            }
        }
        return consumed
    }

    suspend fun markTutorialSeen(tutorialId: String) {
        val clean = tutorialId.trim()
        if (clean.isEmpty()) return
        dataStore.edit { prefs ->
            val current = decodeStringSet(prefs[Keys.SEEN_TUTORIALS])
            if (clean !in current) {
                prefs[Keys.SEEN_TUTORIALS] = encodeStringSet(current + clean)
            }
        }
    }

    suspend fun markTutorialsSeen(tutorialIds: Collection<String>) {
        val cleaned = tutorialIds.map(String::trim).filter(String::isNotEmpty)
        if (cleaned.isEmpty()) return
        dataStore.edit { prefs ->
            val current = decodeStringSet(prefs[Keys.SEEN_TUTORIALS])
            val merged = current + cleaned
            prefs[Keys.SEEN_TUTORIALS] = encodeStringSet(merged)
        }
    }

    suspend fun resetAllTutorials() {
        dataStore.edit { prefs ->
            prefs.remove(Keys.SEEN_TUTORIALS)
            prefs[Keys.SITE_SWITCH_TUTORIAL_SEEN] = false
        }
    }

    /**
     * Exports ONLY safe portable user settings for encrypted backups.
     * Never exports device-local storage roots, tutorial flags, credentials, or keys.
     */
    suspend fun exportPortableSettings(): Map<String, String> = readPortableSettingsSnapshot().second

    internal suspend fun readPortableSettingsSnapshot(): Pair<AppSettings, Map<String, String>> {
        val prefs = dataStore.data.first()
        val legacyPortable = try {
            prefs[Keys.LEGACY_PORTABLE_SETTINGS]
                ?.let { json.decodeFromString(MapSerializer(String.serializer(), String.serializer()), it) }
                .orEmpty()
        } catch (error: SerializationException) {
            RavenLog.w("SettingsDataStore", "Ignoring malformed legacy portable settings", error)
            emptyMap()
        }
        val current = SettingsPortableBackup.mapPreferences(prefs)
        return current to SettingsPortableBackup.buildPortableMap(current, legacyPortable)
    }

    /** Imports portable settings and site languages without altering device-local preferences. */
    suspend fun applyBackupSettings(settingsMap: Map<String, String>, siteLanguages: Map<SiteId, ComicLanguage>) =
        commitBackupSettings(restoreId = null) { settingsMap to siteLanguages }

    /** Records the restore ID in the same edit so retries preserve subsequent user changes. */
    internal suspend fun commitBackupSettings(
        restoreId: String?,
        snapshot: () -> Pair<Map<String, String>, Map<SiteId, ComicLanguage>>,
    ) = updateIncognito { prefs ->
        if (restoreId != null && prefs[Keys.APPLIED_RESTORE_ID] == restoreId) return@updateIncognito
        val (settingsMap, siteLanguages) = snapshot()
        applyBackupEntries(prefs, settingsMap, siteLanguages)
        if (restoreId != null) prefs[Keys.APPLIED_RESTORE_ID] = restoreId
    }

    private fun applyBackupEntries(
        prefs: MutablePreferences,
        settingsMap: Map<String, String>,
        siteLanguages: Map<SiteId, ComicLanguage>,
    ) {
        SettingsPortableBackup.applyPortableEntries(prefs, settingsMap)
        SettingsPortableBackup.applyLegacyPortableEntries(prefs, settingsMap)
        settingsMap[KEY_HIDDEN_SITE_IDS]?.let { raw ->
            prefs.mergeHiddenSites(decodeSiteIdList(raw))
        }
        siteLanguages.forEach { (siteId, language) ->
            val key = Keys.siteLanguage(siteId)
            if (language == ComicLanguage.ALL) {
                prefs.remove(key)
            } else {
                prefs[key] = language.name
            }
        }
    }

    object Keys {
        val ACTIVE_SITE_ID = stringPreferencesKey(KEY_ACTIVE_SITE_ID)
        val STARTUP_DEFAULT_SITE_ID = stringPreferencesKey(KEY_STARTUP_DEFAULT_SITE_ID)
        val PINNED_SITE_IDS = stringPreferencesKey(KEY_PINNED_SITE_IDS)
        val DYNAMIC_SITE_SORTING = booleanPreferencesKey(KEY_DYNAMIC_SITE_SORTING)
        val CROSS_SEARCH_SITE_IDS = stringPreferencesKey(KEY_CROSS_SEARCH_SITE_IDS)
        val SITE_OPEN_COUNTS = stringPreferencesKey(KEY_SITE_OPEN_COUNTS)
        val SECTION_OPEN_COUNTS = stringPreferencesKey(KEY_SECTION_OPEN_COUNTS)
        val TRANSLATE_TAGS = booleanPreferencesKey(KEY_TRANSLATE_TAGS)
        val AUTO_FULLSCREEN = booleanPreferencesKey(KEY_AUTO_FULLSCREEN)
        val PREFERRED_QUALITY = stringPreferencesKey(KEY_PREFERRED_QUALITY)
        val DEFAULT_PLAYBACK_SPEED = floatPreferencesKey(KEY_DEFAULT_PLAYBACK_SPEED)
        val STREAM_CACHE_ENABLED = booleanPreferencesKey(KEY_STREAM_CACHE_ENABLED)
        val SEEK_CACHE_ENABLED = booleanPreferencesKey(KEY_SEEK_CACHE_ENABLED)
        val DOWNLOAD_UNMETERED_ONLY = booleanPreferencesKey(KEY_DOWNLOAD_UNMETERED_ONLY)
        val OFFLINE_CLEANUP_DAYS = intPreferencesKey(KEY_OFFLINE_CLEANUP_DAYS)
        val SERIES_AUTO_CACHE_COUNT = intPreferencesKey(KEY_SERIES_AUTO_CACHE_COUNT)
        val DOWNLOAD_VIEW = stringPreferencesKey(KEY_DOWNLOAD_VIEW)
        val STORAGE_LOCATION = stringPreferencesKey(KEY_STORAGE_LOCATION)
        val PENDING_STORAGE_LOCATION = stringPreferencesKey(KEY_PENDING_STORAGE_LOCATION)
        val THEME_MODE = stringPreferencesKey(KEY_THEME_MODE)
        val DYNAMIC_COLOR_ENABLED = booleanPreferencesKey(KEY_DYNAMIC_COLOR_ENABLED)
        val REDUCE_TRANSPARENCY = booleanPreferencesKey(KEY_REDUCE_TRANSPARENCY)
        val UI_SOUND_EFFECTS_ENABLED = booleanPreferencesKey(KEY_UI_SOUND_EFFECTS_ENABLED)
        val AUTO_UPDATE_CHECK = booleanPreferencesKey(KEY_AUTO_UPDATE_CHECK)
        val SITE_SWITCH_TUTORIAL_SEEN = booleanPreferencesKey(KEY_SITE_SWITCH_TUTORIAL_SEEN)
        val SEEN_TUTORIALS = stringPreferencesKey(KEY_SEEN_TUTORIALS)
        val TAG_DICT_AUTO_SYNC = booleanPreferencesKey(KEY_TAG_DICT_AUTO_SYNC)
        val TAG_DICT_ETAG = stringPreferencesKey(KEY_TAG_DICT_ETAG)
        val TAG_DICT_RELEASE_TAG = stringPreferencesKey(KEY_TAG_DICT_RELEASE_TAG)
        val TAG_DICT_UPDATED_AT = longPreferencesKey(KEY_TAG_DICT_UPDATED_AT)
        val BLOCK_TAGS_GLOBALLY = booleanPreferencesKey(KEY_BLOCK_TAGS_GLOBALLY)
        val BLOCKED_TERMS_ENABLED = booleanPreferencesKey(KEY_BLOCKED_TERMS_ENABLED)
        val AUTOPLAY_VIDEO = booleanPreferencesKey(KEY_AUTOPLAY_VIDEO)
        val AUTO_CONTINUE_QUEUE = booleanPreferencesKey(KEY_AUTO_CONTINUE_QUEUE)
        val BACKGROUND_AUDIO_PLAYBACK = booleanPreferencesKey(KEY_BACKGROUND_AUDIO_PLAYBACK)
        val READER_TAP_ZONES_ENABLED = booleanPreferencesKey(KEY_READER_TAP_ZONES_ENABLED)
        val READER_SHOW_STATUS_BAR = booleanPreferencesKey(KEY_READER_SHOW_STATUS_BAR)
        val READER_PREFETCH_PAGES = intPreferencesKey(KEY_READER_PREFETCH_PAGES)
        val READER_MEMORY_BUDGET_MB = intPreferencesKey(KEY_READER_MEMORY_BUDGET_MB)
        val READER_AUTO_SPLIT_WIDE_PAGES = booleanPreferencesKey(KEY_READER_AUTO_SPLIT_WIDE_PAGES)
        val IMAGE_LOAD_CONCURRENCY = intPreferencesKey(KEY_IMAGE_LOAD_CONCURRENCY)
        val BACKGROUND_SUBSCRIPTION_SYNC = booleanPreferencesKey(KEY_BACKGROUND_SUBSCRIPTION_SYNC)
        val PRIVACY_SCREEN_SECURE = booleanPreferencesKey(KEY_PRIVACY_SCREEN_SECURE)
        val APP_LOCK_ENABLED = booleanPreferencesKey(KEY_APP_LOCK_ENABLED)
        val APP_LOCK_TIMEOUT_SECONDS = intPreferencesKey(KEY_APP_LOCK_TIMEOUT_SECONDS)
        val HIDDEN_SITE_IDS = stringSetPreferencesKey(KEY_HIDDEN_SITE_IDS)
        val INCOGNITO_MODE = booleanPreferencesKey(KEY_INCOGNITO_MODE)
        val INCOGNITO_SITE_IDS = stringSetPreferencesKey(KEY_INCOGNITO_SITE_IDS)
        val WEBDAV_LAST_SYNC_AT = longPreferencesKey(KEY_WEBDAV_LAST_SYNC_AT)
        val UPDATE_NOTIFICATIONS_ENABLED = booleanPreferencesKey(KEY_UPDATE_NOTIFICATIONS_ENABLED)
        val WEBDAV_AUTO_SYNC_STATE = stringPreferencesKey(KEY_WEBDAV_AUTO_SYNC_STATE)
        internal val APPLIED_RESTORE_ID = stringPreferencesKey("applied_backup_restore_id")
        val LEGACY_PORTABLE_SETTINGS = stringPreferencesKey(KEY_LEGACY_PORTABLE_SETTINGS)
        val SUBTITLE_FONT_SCALE = floatPreferencesKey(KEY_SUBTITLE_FONT_SCALE)
        val SUBTITLE_BOTTOM_MARGIN_FRACTION = floatPreferencesKey(KEY_SUBTITLE_BOTTOM_MARGIN_FRACTION)
        val SUBTITLE_STROKE_ALPHA = floatPreferencesKey(KEY_SUBTITLE_STROKE_ALPHA)
        val DEFAULT_RESIZE_MODE = stringPreferencesKey(KEY_DEFAULT_RESIZE_MODE)
        val VOLUME_BOOST_PERCENT = intPreferencesKey(KEY_VOLUME_BOOST_PERCENT)
        val SERIES_RETENTION_MAX_CHAPTERS = intPreferencesKey(KEY_SERIES_RETENTION_MAX_CHAPTERS)
        val AUTO_DELETE_READ_CHAPTERS = booleanPreferencesKey(KEY_AUTO_DELETE_READ_CHAPTERS)

        fun siteLanguage(siteId: SiteId): Preferences.Key<String> =
            stringPreferencesKey("$SITE_LANGUAGE_PREFIX${siteId.value}")

        fun siteExploreFilter(siteId: SiteId): Preferences.Key<String> =
            stringPreferencesKey("$SITE_EXPLORE_FILTER_PREFIX${siteId.value}")
    }

    companion object {
        /** Produces `raven_settings.preferences_pb` via [Context.preferencesDataStoreFile]. */
        const val FILE_NAME: String = "raven_settings"

        const val KEY_ACTIVE_SITE_ID: String = "active_site_id"
        const val KEY_STARTUP_DEFAULT_SITE_ID: String = "startup_default_site_id"
        const val KEY_PINNED_SITE_IDS: String = "pinned_site_ids"
        const val KEY_DYNAMIC_SITE_SORTING: String = "dynamic_site_sorting"
        const val KEY_CROSS_SEARCH_SITE_IDS: String = "cross_search_site_ids"
        const val KEY_SITE_OPEN_COUNTS: String = "site_open_counts"
        const val KEY_SECTION_OPEN_COUNTS: String = "section_open_counts"
        const val SITE_LANGUAGE_PREFIX: String = "site_language_"
        const val SITE_EXPLORE_FILTER_PREFIX: String = "site_explore_filter_"
        const val KEY_TRANSLATE_TAGS: String = "translate_tags"
        const val KEY_AUTO_FULLSCREEN: String = "auto_fullscreen"
        const val KEY_PREFERRED_QUALITY: String = "preferred_quality"
        const val KEY_DEFAULT_PLAYBACK_SPEED: String = "default_playback_speed"
        const val KEY_STREAM_CACHE_ENABLED: String = "stream_cache_enabled"
        const val KEY_SEEK_CACHE_ENABLED: String = "seek_cache_enabled"
        const val KEY_DOWNLOAD_UNMETERED_ONLY: String = "download_unmetered_only"
        const val KEY_OFFLINE_CLEANUP_DAYS: String = "offline_cleanup_days"
        const val KEY_SERIES_AUTO_CACHE_COUNT: String = "series_auto_cache_count"
        const val KEY_DOWNLOAD_VIEW: String = "download_view"
        const val KEY_STORAGE_LOCATION: String = "storage_location"
        const val KEY_PENDING_STORAGE_LOCATION: String = "pending_storage_location"
        const val KEY_THEME_MODE: String = "theme_mode"
        const val KEY_DYNAMIC_COLOR_ENABLED: String = "dynamic_color_enabled"
        const val KEY_REDUCE_TRANSPARENCY: String = "reduce_transparency"
        const val KEY_UI_SOUND_EFFECTS_ENABLED: String = "ui_sound_effects_enabled"
        const val KEY_AUTO_UPDATE_CHECK: String = "auto_update_check"
        const val KEY_SITE_SWITCH_TUTORIAL_SEEN: String = "site_switch_tutorial_seen"
        const val KEY_SEEN_TUTORIALS: String = "seen_tutorials"
        const val KEY_TAG_DICT_AUTO_SYNC: String = "tag_dict_auto_sync"
        const val KEY_TAG_DICT_ETAG: String = "tag_dict_etag"
        const val KEY_TAG_DICT_RELEASE_TAG: String = "tag_dict_release_tag"
        const val KEY_TAG_DICT_UPDATED_AT: String = "tag_dict_updated_at"
        const val KEY_BLOCK_TAGS_GLOBALLY: String = "block_tags_globally"
        const val KEY_BLOCKED_TERMS_ENABLED: String = "blocked_terms_enabled"
        const val KEY_AUTOPLAY_VIDEO: String = "autoplay_video"
        const val KEY_AUTO_CONTINUE_QUEUE: String = "auto_continue_queue"
        const val KEY_BACKGROUND_AUDIO_PLAYBACK: String = "background_audio_playback"
        const val KEY_READER_TAP_ZONES_ENABLED: String = "reader_tap_zones_enabled"
        const val KEY_READER_SHOW_STATUS_BAR: String = "reader_show_status_bar"
        const val KEY_READER_PREFETCH_PAGES: String = "reader_prefetch_pages"
        const val KEY_READER_MEMORY_BUDGET_MB: String = "reader_memory_budget_mb"
        const val KEY_READER_AUTO_SPLIT_WIDE_PAGES: String = "reader_auto_split_wide_pages"
        const val KEY_IMAGE_LOAD_CONCURRENCY: String = "image_load_concurrency"
        const val KEY_BACKGROUND_SUBSCRIPTION_SYNC: String = "background_subscription_sync"
        const val KEY_PRIVACY_SCREEN_SECURE: String = "privacy_screen_secure"
        const val KEY_APP_LOCK_ENABLED: String = "app_lock_enabled"
        const val KEY_APP_LOCK_TIMEOUT_SECONDS: String = "app_lock_timeout_seconds"
        const val KEY_HIDDEN_SITE_IDS: String = "hidden_site_ids"
        const val KEY_INCOGNITO_MODE: String = "incognito_mode"
        const val KEY_INCOGNITO_SITE_IDS: String = "incognito_site_ids"
        const val KEY_WEBDAV_LAST_SYNC_AT: String = "webdav_last_sync_at"
        const val KEY_UPDATE_NOTIFICATIONS_ENABLED: String = "update_notifications_enabled"
        private const val KEY_WEBDAV_AUTO_SYNC_STATE: String = "webdav_auto_sync_state"
        const val KEY_LEGACY_PORTABLE_SETTINGS: String = "legacy_portable_settings"
        const val KEY_SUBTITLE_FONT_SCALE: String = "subtitle_font_scale"
        const val KEY_SUBTITLE_BOTTOM_MARGIN_FRACTION: String = "subtitle_bottom_margin_fraction"
        const val KEY_SUBTITLE_STROKE_ALPHA: String = "subtitle_stroke_alpha"
        const val KEY_DEFAULT_RESIZE_MODE: String = "default_resize_mode"
        const val KEY_VOLUME_BOOST_PERCENT: String = "volume_boost_percent"
        const val KEY_SERIES_RETENTION_MAX_CHAPTERS: String = "series_retention_max_chapters"
        const val KEY_AUTO_DELETE_READ_CHAPTERS: String = "auto_delete_read_chapters"

        /** Keys safe to include in encrypted cross-device backups (never device paths/credentials). */
        val PORTABLE_BACKUP_KEYS: Set<String> = setOf(
            KEY_ACTIVE_SITE_ID,
            KEY_STARTUP_DEFAULT_SITE_ID,
            KEY_PINNED_SITE_IDS,
            KEY_DYNAMIC_SITE_SORTING,
            KEY_CROSS_SEARCH_SITE_IDS,
            KEY_HIDDEN_SITE_IDS,
            KEY_INCOGNITO_SITE_IDS,
            KEY_TRANSLATE_TAGS,
            KEY_AUTO_FULLSCREEN,
            KEY_PREFERRED_QUALITY,
            KEY_DEFAULT_PLAYBACK_SPEED,
            KEY_STREAM_CACHE_ENABLED,
            KEY_SEEK_CACHE_ENABLED,
            KEY_DOWNLOAD_UNMETERED_ONLY,
            KEY_OFFLINE_CLEANUP_DAYS,
            KEY_SERIES_AUTO_CACHE_COUNT,
            KEY_DOWNLOAD_VIEW,
            KEY_THEME_MODE,
            KEY_DYNAMIC_COLOR_ENABLED,
            KEY_REDUCE_TRANSPARENCY,
            KEY_UI_SOUND_EFFECTS_ENABLED,
            KEY_AUTO_UPDATE_CHECK,
            KEY_TAG_DICT_AUTO_SYNC,
            KEY_BLOCK_TAGS_GLOBALLY,
            KEY_BLOCKED_TERMS_ENABLED,
            KEY_AUTOPLAY_VIDEO,
            KEY_AUTO_CONTINUE_QUEUE,
            KEY_BACKGROUND_AUDIO_PLAYBACK,
            KEY_READER_TAP_ZONES_ENABLED,
            KEY_READER_SHOW_STATUS_BAR,
            KEY_READER_PREFETCH_PAGES,
            KEY_READER_AUTO_SPLIT_WIDE_PAGES,
            KEY_BACKGROUND_SUBSCRIPTION_SYNC,
            KEY_SUBTITLE_FONT_SCALE,
            KEY_SUBTITLE_BOTTOM_MARGIN_FRACTION,
            KEY_SUBTITLE_STROKE_ALPHA,
            KEY_DEFAULT_RESIZE_MODE,
            KEY_VOLUME_BOOST_PERCENT,
            KEY_SERIES_RETENTION_MAX_CHAPTERS,
            KEY_AUTO_DELETE_READ_CHAPTERS,
        )

        internal fun normalizeIncognitoSites(siteIds: Set<String>): Set<String> = siteIds.mapNotNull { raw ->
            raw.trim().takeIf(String::isNotEmpty)?.let { SiteId.of(it).value }
        }.toSet()

        private val json = RavenTypeConverters.json
        private val stringListSerializer = ListSerializer(String.serializer())

        internal fun decodeStringSet(raw: String?): Set<String> {
            if (raw.isNullOrBlank()) return emptySet()
            return runCatching {
                json.decodeFromString(stringListSerializer, raw)
                    .map(String::trim)
                    .filter(String::isNotEmpty)
                    .toSet()
            }.getOrDefault(emptySet())
        }

        private fun encodeStringSet(values: Set<String>): String =
            json.encodeToString(stringListSerializer, values.toList().sorted())

        private fun incrementSiteOpenIfAllowed(prefs: MutablePreferences, siteId: SiteId) {
            if (prefs[Keys.INCOGNITO_MODE] == true || siteId.value in prefs[Keys.INCOGNITO_SITE_IDS].orEmpty()) return
            val current = decodeSiteOpenCounts(prefs[Keys.SITE_OPEN_COUNTS]).toMutableMap()
            val prev = current[siteId] ?: 0
            current[siteId] = (prev + 1).coerceAtLeast(1)
            prefs[Keys.SITE_OPEN_COUNTS] = encodeSiteOpenCounts(current)
        }

        private fun incrementSectionOpenIfAllowed(
            prefs: MutablePreferences,
            siteId: SiteId,
            sectionId: String,
        ) {
            if (prefs[Keys.INCOGNITO_MODE] == true || siteId.value in prefs[Keys.INCOGNITO_SITE_IDS].orEmpty()) return
            val outer = decodeSectionOpenCounts(prefs[Keys.SECTION_OPEN_COUNTS])
                .mapValues { (_, inner) -> inner.toMutableMap() }
                .toMutableMap()
            val inner = outer.getOrPut(siteId) { LinkedHashMap() }
            val prev = inner[sectionId] ?: 0
            inner[sectionId] = (prev + 1).coerceAtLeast(1)
            prefs[Keys.SECTION_OPEN_COUNTS] = encodeSectionOpenCounts(outer)
        }

        fun createDataStore(context: Context): DataStore<Preferences> =
            PreferenceDataStoreFactory.create(
                corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
                produceFile = { context.applicationContext.preferencesDataStoreFile(FILE_NAME) },
            )

        internal fun decodeDownloadView(raw: String?): DownloadViewPreferences {
            if (raw.isNullOrBlank()) return DownloadViewPreferences()
            return runCatching {
                json.decodeFromString(DownloadViewPreferences.serializer(), raw)
            }.getOrDefault(DownloadViewPreferences())
        }

        internal fun encodeSiteIdList(siteIds: List<SiteId>): String =
            if (siteIds.isEmpty()) "[]"
            else json.encodeToString(stringListSerializer, siteIds.map { it.value })

        internal fun decodeSiteIdList(raw: String?): List<SiteId> {
            if (raw.isNullOrBlank() || raw == "[]") return emptyList()
            val trimmed = raw.trim()
            if (trimmed.startsWith('[')) {
                return runCatching {
                    json.decodeFromString(stringListSerializer, trimmed)
                        .mapNotNull { token -> token.trim().takeIf(String::isNotEmpty)?.let(SiteId::of) }
                }.getOrDefault(emptyList())
            }
            // Fallback for comma-separated legacy values (e.g. R34V `cross_search_sites`)
            return trimmed.split(',')
                .mapNotNull { token -> token.trim().takeIf(String::isNotEmpty)?.let(SiteId::of) }
        }

        internal fun parseStorageLocationOrNull(raw: String?): StorageLocation? {
            if (raw.isNullOrBlank()) return null
            return StorageLocation.entries.firstOrNull { it.name == raw.trim() }
        }
    }
}
