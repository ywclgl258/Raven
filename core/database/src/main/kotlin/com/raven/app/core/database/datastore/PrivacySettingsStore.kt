package com.raven.app.core.database.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import com.raven.app.core.database.datastore.SettingsKeys as Keys
import com.raven.app.core.model.SiteId

/** Privacy surface: incognito scoping, app lock and secure-screen policy. */
class PrivacySettingsStore internal constructor(
    private val store: DataStore<Preferences>,
    private val incognito: IncognitoSettings,
) {

    suspend fun setPrivacyScreenSecure(enabled: Boolean) = store.setPreference(Keys.PRIVACY_SCREEN_SECURE, enabled)

    suspend fun setAppLockEnabled(enabled: Boolean) = store.setPreference(Keys.APP_LOCK_ENABLED, enabled)

    suspend fun setAppLockTimeoutSeconds(seconds: Int) =
        store.setPreference(Keys.APP_LOCK_TIMEOUT_SECONDS, seconds.coerceIn(0, 3600))

    fun isIncognitoForSite(siteId: String? = null): Boolean = incognito.isIncognitoForSite(siteId)

    fun isIncognitoForSite(siteId: SiteId?): Boolean = isIncognitoForSite(siteId?.value)

    suspend fun isIncognitoForSiteAsync(siteId: String? = null): Boolean = incognito.isIncognitoForSiteAsync(siteId)

    suspend fun setIncognitoMode(enabled: Boolean) = incognito.setIncognitoMode(enabled)

    suspend fun setIncognitoSiteIds(siteIds: Set<String>) = incognito.setIncognitoSiteIds(siteIds)

    suspend fun setSiteIncognito(siteId: SiteId, enabled: Boolean) = setSiteIncognito(siteId.value, enabled)

    suspend fun setSiteIncognito(siteId: String, enabled: Boolean) = incognito.setSiteIncognito(siteId, enabled)
}
