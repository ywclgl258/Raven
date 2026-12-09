package com.raven.app.core.database.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import com.raven.app.core.database.datastore.SettingsKeys as Keys
import com.raven.app.core.database.datastore.SettingsSerialization.encodeWebDavAutoSyncState
import com.raven.app.core.database.model.WebDavAutoSyncState

/** Remote sync surfaces: WebDAV state, tag dictionary sync and update/background sync toggles. */
class SyncSettingsStore internal constructor(private val store: DataStore<Preferences>) {

    suspend fun setAutoUpdateCheck(enabled: Boolean) = store.setPreference(Keys.AUTO_UPDATE_CHECK, enabled)

    suspend fun setUpdateNotificationsEnabled(enabled: Boolean) =
        store.setPreference(Keys.UPDATE_NOTIFICATIONS_ENABLED, enabled)

    suspend fun setBackgroundSubscriptionSync(enabled: Boolean) =
        store.setPreference(Keys.BACKGROUND_SUBSCRIPTION_SYNC, enabled)

    suspend fun setTagDictAutoSync(enabled: Boolean) = store.setPreference(Keys.TAG_DICT_AUTO_SYNC, enabled)

    suspend fun setTagDictEtag(etag: String) = store.setPreference(Keys.TAG_DICT_ETAG, etag.trim())

    suspend fun setTagDictReleaseTag(releaseTag: String) =
        store.setPreference(Keys.TAG_DICT_RELEASE_TAG, releaseTag.trim())

    suspend fun setTagDictUpdatedAt(updatedAt: Long) =
        store.setPreference(Keys.TAG_DICT_UPDATED_AT, updatedAt.coerceAtLeast(0L))

    suspend fun setTagDictSyncState(etag: String, releaseTag: String, updatedAt: Long) {
        store.edit { prefs ->
            prefs[Keys.TAG_DICT_ETAG] = etag.trim()
            prefs[Keys.TAG_DICT_RELEASE_TAG] = releaseTag.trim()
            prefs[Keys.TAG_DICT_UPDATED_AT] = updatedAt.coerceAtLeast(0L)
        }
    }

    suspend fun setWebDavSyncCompleted(epochMs: Long, state: WebDavAutoSyncState) {
        store.edit { prefs ->
            prefs[Keys.WEBDAV_LAST_SYNC_AT] = epochMs.coerceAtLeast(0L)
            prefs[Keys.WEBDAV_AUTO_SYNC_STATE] = encodeWebDavAutoSyncState(state)
        }
    }

    suspend fun setWebDavAutoSyncState(state: WebDavAutoSyncState) =
        store.setPreference(Keys.WEBDAV_AUTO_SYNC_STATE, encodeWebDavAutoSyncState(state))

    suspend fun clearWebDavSyncState() {
        store.edit { prefs ->
            prefs.remove(Keys.WEBDAV_LAST_SYNC_AT)
            prefs.remove(Keys.WEBDAV_AUTO_SYNC_STATE)
        }
    }
}
