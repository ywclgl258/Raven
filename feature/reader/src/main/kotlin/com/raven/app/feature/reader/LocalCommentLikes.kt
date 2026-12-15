package com.raven.app.feature.reader

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.suspendRunCatching
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import java.io.IOException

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

internal data class LikeSelection(val ids: Set<String>?, val toggle: (String) -> Unit)

@Composable
internal fun rememberLocalLikes(
    site: SiteId?,
    subject: String?,
    chapter: Boolean,
    composer: CommentComposer?,
): LikeSelection? {
    if (site == null || subject == null || composer?.options?.localLikes != true) return null
    val store = koinInject<LocalCommentLikes>()
    val group = LocalCommentLikes.group(site, chapter, subject)
    return key(group) {
        val scope = rememberCoroutineScope()
        val flow = remember(store, group, composer) {
            store.observe(group).catch { error ->
                if (error !is IOException) throw error
                RavenLog.w("LocalCommentLikes", "Cannot read saved likes")
                composer.localError()
            }
        }
        val ids by flow.collectAsStateWithLifecycle(initialValue = null)
        LikeSelection(ids) { id ->
            scope.launch {
                suspendRunCatching { store.toggle(group, id) }.onFailure { composer.localError() }
            }
        }
    }
}
