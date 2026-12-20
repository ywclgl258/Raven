package com.raven.app.core.database.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.datastore.SettingsKeys as Keys
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.database.model.ExploreFilterState
import com.raven.app.core.model.SiteId
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Owns the fail-closed incognito policy and the per-instance browsing overlay. */
internal class IncognitoSettings(private val store: DataStore<Preferences>) {
    private data class Policy(val global: Boolean, val siteIds: Set<String>) {
        fun appliesTo(siteId: String?): Boolean = global || (siteId != null && siteId in siteIds)
    }

    private val mutex = Mutex()
    private var canSeedFromEmission = true
    @Volatile private var policy: Policy? = null
    private val sessionActiveSite = MutableStateFlow<SiteId?>(null)
    private val sessionFilters = MutableStateFlow<Map<SiteId, ExploreFilterState>>(emptyMap())

    /** A switch the UI shows before its DataStore write is visible; never outlives that write. */
    private data class PendingSite(val target: SiteId, val from: SiteId)
    private val pendingActiveSite = MutableStateFlow<PendingSite?>(null)

    fun withSessionOverlay(persisted: Flow<AppSettings>): Flow<AppSettings> = combine(
        persisted,
        sessionActiveSite,
        sessionFilters,
        pendingActiveSite,
        ::overlaySettings,
    ).distinctUntilChanged()

    private fun overlaySettings(
        persisted: AppSettings,
        activeSite: SiteId?,
        filters: Map<SiteId, ExploreFilterState>,
        pending: PendingSite?,
    ): AppSettings {
        // Any persisted value other than the one we switched away from settles the pending switch.
        if (pending != null && persisted.activeSiteId != pending.from) pendingActiveSite.compareAndSet(pending, null)
        val optimistic = pending?.takeIf { persisted.activeSiteId == it.from && !persisted.isIncognitoForSite(it.target) }?.target
        val effectiveActiveSite = activeSite?.takeIf { persisted.isIncognitoForSite(it) } ?: optimistic ?: persisted.activeSiteId
        val effectiveFilters = mergeExploreFilters(persisted, filters)
        return if (effectiveActiveSite == persisted.activeSiteId && effectiveFilters === persisted.siteExploreFilters) {
            persisted
        } else {
            persisted.copy(activeSiteId = effectiveActiveSite, siteExploreFilters = effectiveFilters)
        }
    }

    private fun mergeExploreFilters(
        persisted: AppSettings,
        filters: Map<SiteId, ExploreFilterState>,
    ): Map<SiteId, ExploreFilterState> {
        if (filters.isEmpty()) return persisted.siteExploreFilters
        val merged = LinkedHashMap(persisted.siteExploreFilters)
        for ((site, filter) in filters) {
            if (!persisted.isIncognitoForSite(site)) continue
            if (filter.isEmpty) merged.remove(site) else merged[site] = filter
        }
        return merged
    }

    fun isIncognitoForSite(siteId: String?): Boolean = policy?.appliesTo(siteId) ?: true

    suspend fun isIncognitoForSiteAsync(siteId: String?): Boolean = try {
        (policy ?: hydrate()).appliesTo(siteId)
    } catch (error: IOException) {
        RavenLog.w("SettingsDataStore", "Unable to read incognito policy; skipping persistence", error)
        true
    }

    suspend fun seedFromEmission(prefs: Preferences) {
        if (policy == null) hydrate(prefs)
    }

    private suspend fun hydrate(observed: Preferences? = null): Policy = mutex.withLock {
        policy ?: run {
            val snapshot = observed?.takeIf { canSeedFromEmission } ?: store.data.first()
            snapshot.incognitoPolicy().also { policy = it }
        }
    }

    suspend fun setIncognitoMode(enabled: Boolean) = updatePolicy(clearActiveSite = !enabled) { prefs ->
        prefs[Keys.INCOGNITO_MODE] = enabled
    }

    suspend fun setIncognitoSiteIds(siteIds: Set<String>) = updatePolicy { prefs ->
        prefs[Keys.INCOGNITO_SITE_IDS] = normalizeIncognitoSiteIds(siteIds)
    }

    suspend fun setSiteIncognito(siteId: String, enabled: Boolean) = updatePolicy { prefs ->
        val value = SiteId.of(siteId).value
        val current = prefs.incognitoPolicy().siteIds
        prefs[Keys.INCOGNITO_SITE_IDS] = if (enabled) current + value else current - value
    }

    suspend fun updatePolicy(clearActiveSite: Boolean = false, transform: (MutablePreferences) -> Unit) {
        mutex.withLock {
            // An emission already queued by another collector can predate the write.
            canSeedFromEmission = false
            policy = null
            val committed = store.edit { transform(it) }.incognitoPolicy()
            policy = committed
            if (!committed.global) {
                sessionFilters.update { filters -> filters.filterKeys { it.value in committed.siteIds } }
                sessionActiveSite.update { active -> active?.takeIf { !clearActiveSite && it.value in committed.siteIds } }
            }
        }
    }

    suspend fun selectActiveSite(siteId: SiteId, recordOpen: Boolean) {
        if (isIncognitoForSiteAsync(siteId.value)) {
            sessionActiveSite.value = siteId
            return
        }
        sessionActiveSite.value = null
        // Publish the switch now; the durable write (temp file + fsync) finishes off the critical path.
        val from = SettingsSerialization.decodeSiteId(store.data.first()[Keys.ACTIVE_SITE_ID]) ?: AppSettings.DEFAULT_ACTIVE_SITE_ID
        val pending = PendingSite(siteId, from).takeIf { from != siteId }
        pending?.let { pendingActiveSite.value = it }
        val committed = try {
            store.edit { prefs ->
                if (prefs.incognitoPolicy().appliesTo(siteId.value)) return@edit
                prefs[Keys.ACTIVE_SITE_ID] = siteId.value
                if (recordOpen) incrementSiteOpenIfAllowed(prefs, siteId)
            }
        } catch (error: Throwable) {
            pending?.let { pendingActiveSite.compareAndSet(it, null) }
            throw error
        }
        if (pending != null && committed[Keys.ACTIVE_SITE_ID] != siteId.value) pendingActiveSite.compareAndSet(pending, null)
    }

    suspend fun recordSiteOpen(siteId: SiteId) {
        if (isIncognitoForSiteAsync(siteId.value)) return
        store.edit { prefs -> incrementSiteOpenIfAllowed(prefs, siteId) }
    }

    suspend fun recordSectionOpen(siteId: SiteId, sectionId: String) {
        if (isIncognitoForSiteAsync(siteId.value)) return
        val section = sectionId.recordableSectionId() ?: return
        store.edit { prefs -> incrementSectionOpenIfAllowed(prefs, siteId, section) }
    }

    suspend fun setExploreFilter(
        siteId: SiteId,
        filter: ExploreFilterState?,
        recordedSectionId: String? = null,
        skipHiddenSites: Boolean = false,
    ) {
        if (isIncognitoForSiteAsync(siteId.value)) {
            sessionFilters.update { it + (siteId to (filter ?: ExploreFilterState())) }
            return
        }
        sessionFilters.update { it - siteId }
        val section = recordedSectionId.recordableSectionId()
        val key = Keys.siteExploreFilter(siteId)
        store.edit { prefs ->
            if (prefs.incognitoPolicy().appliesTo(siteId.value)) return@edit
            if (skipHiddenSites && siteId.value in prefs[Keys.HIDDEN_SITE_IDS].orEmpty()) return@edit
            if (filter == null || filter.isEmpty) {
                prefs.remove(key)
            } else {
                prefs[key] = SettingsSerialization.encodeExploreFilter(filter)
            }
            if (section != null) incrementSectionOpenIfAllowed(prefs, siteId, section)
        }
    }

    private fun Preferences.incognitoPolicy() = Policy(
        global = this[Keys.INCOGNITO_MODE] == true,
        siteIds = normalizeIncognitoSiteIds(this[Keys.INCOGNITO_SITE_IDS].orEmpty()),
    )

    private fun String?.recordableSectionId(): String? =
        this?.trim()?.takeIf { it.isNotEmpty() && !it.equals("chapters", ignoreCase = true) }
}

internal fun normalizeIncognitoSiteIds(siteIds: Set<String>): Set<String> =
    siteIds.mapNotNull { SettingsSerialization.decodeSiteId(it)?.value }.toSet()
