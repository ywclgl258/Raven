package com.raven.app

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.GalleryImageCounts
import com.raven.app.core.sitespi.LruCache
import java.security.MessageDigest
import kotlinx.coroutines.flow.first

/** Only the host persists public declarations. No queries, URLs or private reads go into the cache. */
internal fun attachAlbumCounts(
    counts: GalleryImageCounts,
    site: SiteId,
    store: DataStore<Preferences>,
    isPrivate: suspend () -> Boolean,
) {
    val privateCounts = LruCache<String, Int>(128)
    fun key(id: String): Preferences.Key<Int> {
        val digest = MessageDigest.getInstance("SHA-256").digest("${site.value}:$id".encodeToByteArray())
        return intPreferencesKey(digest.toHexString())
    }
    counts.attach(
        load = { id -> if (isPrivate()) privateCounts.get(id) ?: store.data.first()[key(id)] else store.data.first()[key(id)] },
        save = { values ->
            if (isPrivate()) values.forEach { (id, count) -> privateCounts.put(id, count) }
            else store.edit { prefs -> values.forEach { (id, count) -> prefs[key(id)] = count } }
        },
    )
}
