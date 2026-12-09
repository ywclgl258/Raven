package com.raven.app.core.database.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import com.raven.app.core.database.datastore.SettingsKeys as Keys
import com.raven.app.core.database.datastore.SettingsSerialization.decodeSiteIdList
import com.raven.app.core.database.datastore.SettingsSerialization.encodeSiteIdList
import com.raven.app.core.database.model.ExploreFilterState
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.SiteId

/** Site discovery scope, selection, pinning, ordering, language and per-site explore filters. */
class SiteSettingsStore internal constructor(
    private val store: DataStore<Preferences>,
    private val incognito: IncognitoSettings,
    private val discovery: DiscoverySettings,
) {

    suspend fun selectDiscoveryScope(scope: DiscoveryScope) = discovery.selectScope(scope)

    suspend fun setActiveSiteId(siteId: SiteId) = incognito.selectActiveSite(siteId, recordOpen = false)

    suspend fun selectActiveSiteAndRecordOpen(siteId: SiteId) = incognito.selectActiveSite(siteId, recordOpen = true)

    suspend fun recordSiteOpen(siteId: SiteId) = incognito.recordSiteOpen(siteId)

    suspend fun recordSectionOpen(siteId: SiteId, sectionId: String) = incognito.recordSectionOpen(siteId, sectionId)

    suspend fun setSiteExploreFilter(siteId: SiteId, filter: ExploreFilterState?) =
        incognito.setExploreFilter(siteId, filter)

    suspend fun setSiteExploreFilterAndRecordSection(
        siteId: SiteId,
        filter: ExploreFilterState?,
        recordedSectionId: String?,
    ) = incognito.setExploreFilter(siteId, filter, recordedSectionId, skipHiddenSites = true)

    suspend fun setStartupDefaultSiteId(siteId: SiteId?) {
        store.edit { prefs ->
            if (siteId == null) prefs.remove(Keys.STARTUP_DEFAULT_SITE_ID)
            else prefs[Keys.STARTUP_DEFAULT_SITE_ID] = siteId.value
        }
    }

    suspend fun setPinnedSiteIds(siteIds: List<SiteId>) =
        store.setPreference(Keys.PINNED_SITE_IDS, encodeSiteIdList(siteIds.distinct()))

    suspend fun togglePinnedSite(siteId: SiteId): List<SiteId> {
        var result: List<SiteId> = emptyList()
        store.edit { prefs ->
            val current = decodeSiteIdList(prefs[Keys.PINNED_SITE_IDS])
            val next = if (siteId in current) current - siteId else current + siteId
            prefs[Keys.PINNED_SITE_IDS] = encodeSiteIdList(next)
            result = next
        }
        return result
    }

    suspend fun setDynamicSiteSorting(enabled: Boolean) = store.setPreference(Keys.DYNAMIC_SITE_SORTING, enabled)

    suspend fun setCrossSearchSiteIds(siteIds: List<SiteId>) =
        store.setPreference(Keys.CROSS_SEARCH_SITE_IDS, encodeSiteIdList(siteIds.distinct()))

    suspend fun setSiteLanguage(siteId: SiteId, language: ComicLanguage) {
        store.edit { prefs -> prefs.writeSiteLanguage(siteId, language) }
    }

    suspend fun setTranslateTags(enabled: Boolean) = store.setPreference(Keys.TRANSLATE_TAGS, enabled)

    suspend fun setSiteHidden(siteId: SiteId, hidden: Boolean) {
        val value = SiteId.of(siteId.value).value
        store.edit { prefs ->
            val current = prefs[Keys.HIDDEN_SITE_IDS].orEmpty()
            prefs[Keys.HIDDEN_SITE_IDS] = if (hidden) current + value else current - value
        }
    }

    /** Make imported site markers durable before Room exposes restored media rows. */
    internal suspend fun applyBackupHiddenSites(hiddenSites: Set<SiteId>) {
        if (hiddenSites.isEmpty()) return
        store.edit { prefs -> prefs.mergeHiddenSites(hiddenSites) }
    }
}
