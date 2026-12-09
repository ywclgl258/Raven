package com.raven.app.core.database.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import com.raven.app.core.database.datastore.SettingsKeys as Keys
import com.raven.app.core.database.datastore.SettingsSerialization.decodeDownloadView
import com.raven.app.core.database.datastore.SettingsSerialization.encodeDownloadView
import com.raven.app.core.database.datastore.SettingsSerialization.parseStorageLocationOrNull
import com.raven.app.core.database.model.DownloadViewPreferences
import com.raven.app.core.database.model.OfflineAutoCleanupPolicy
import com.raven.app.core.model.StorageLocation

/** Download and storage policy: sorting, grouping, cleanup, retention and storage location. */
class DownloadSettingsStore internal constructor(private val store: DataStore<Preferences>) {

    suspend fun setOfflineCleanup(policy: OfflineAutoCleanupPolicy) =
        store.setPreference(Keys.OFFLINE_CLEANUP_DAYS, policy.days)

    suspend fun setSeriesAutoCacheCount(count: Int) =
        store.setPreference(Keys.SERIES_AUTO_CACHE_COUNT, count.coerceIn(1, 5))

    suspend fun setDownloadUnmeteredOnly(enabled: Boolean) = store.setPreference(Keys.DOWNLOAD_UNMETERED_ONLY, enabled)

    suspend fun setDownloadSort(sort: String) = updateDownloadView { it.copy(sort = sort) }

    suspend fun setDownloadGroupMode(groupMode: String) = updateDownloadView { it.copy(groupMode = groupMode) }

    suspend fun setDownloadTagMatchAll(matchAll: Boolean) = updateDownloadView { it.copy(tagMatchAll = matchAll) }

    suspend fun setFavoritesGroupMode(groupMode: String) = store.setPreference(Keys.FAVORITES_GROUP_MODE, groupMode)

    suspend fun setStorageLocation(location: StorageLocation) =
        store.setPreference(Keys.STORAGE_LOCATION, location.name)

    suspend fun setPendingStorageLocation(location: StorageLocation?) =
        store.setPreference(Keys.PENDING_STORAGE_LOCATION, location?.name.orEmpty())

    suspend fun applyPendingStorageLocation(): StorageLocation? {
        var applied: StorageLocation? = null
        store.edit { prefs ->
            val pending = parseStorageLocationOrNull(prefs[Keys.PENDING_STORAGE_LOCATION]) ?: return@edit
            prefs[Keys.STORAGE_LOCATION] = pending.name
            prefs[Keys.PENDING_STORAGE_LOCATION] = ""
            applied = pending
        }
        return applied
    }

    suspend fun setSeriesRetentionMaxChapters(maxChapters: Int) =
        store.setPreference(Keys.SERIES_RETENTION_MAX_CHAPTERS, maxChapters.coerceAtLeast(0))

    suspend fun setAutoDeleteReadChapters(enabled: Boolean) =
        store.setPreference(Keys.AUTO_DELETE_READ_CHAPTERS, enabled)

    private suspend fun updateDownloadView(change: (DownloadViewPreferences) -> DownloadViewPreferences) {
        store.edit { prefs ->
            val current = decodeDownloadView(prefs[Keys.DOWNLOAD_VIEW])
            prefs[Keys.DOWNLOAD_VIEW] = encodeDownloadView(change(current))
        }
    }
}
