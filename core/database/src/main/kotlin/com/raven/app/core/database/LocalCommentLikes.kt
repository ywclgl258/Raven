package com.raven.app.core.database

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** Device-only. No account, author, URL or comment body is stored or sent to a plugin. */
class LocalCommentLikes(private val store: DataStore<Preferences>) {
    fun observe(group: String): Flow<Set<String>> =
        store.data.map { it[stringSetPreferencesKey(group)].orEmpty() }

    suspend fun toggle(group: String, id: String) {
        val key = stringSetPreferencesKey(group)
        store.edit { prefs ->
            val current = prefs[key].orEmpty()
            val updated = if (id in current) current - id else current + id
            if (updated.isEmpty()) prefs.remove(key) else prefs[key] = updated
        }
    }

    companion object {
        fun group(site: SiteId, chapter: Boolean, subject: String): String =
            "${site.value}:$chapter:$subject"
    }
}
