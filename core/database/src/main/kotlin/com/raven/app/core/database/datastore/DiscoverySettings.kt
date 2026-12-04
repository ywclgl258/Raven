package com.raven.app.core.database.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.converter.RavenTypeConverters
import com.raven.app.core.database.datastore.SettingsDataStore.Keys
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import java.io.IOException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retryWhen
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException

@Serializable
data class DiscoveryScope(val siteId: SiteId, val kind: MediaKind)

@Serializable
data class DiscoveryInterest(
    val scope: DiscoveryScope,
    val sectionId: String? = null,
    val tag: TagRef? = null,
    val enabled: Boolean = true,
)

data class DiscoveryPreferences(val scope: DiscoveryScope?, val interest: DiscoveryInterest?)

/** Local settings accessed independently of the portable settings and backup whitelist. */
class DiscoverySettings internal constructor(private val store: DataStore<Preferences>) {
    val preferences = store.data.map { prefs ->
        DiscoveryPreferences(prefs.read<DiscoveryScope>(SCOPE), prefs.read<DiscoveryInterest>(INTEREST))
    }.retryWhen { error, _ ->
        if (error !is IOException) return@retryWhen false
        delay(1_000L)
        true
    }.distinctUntilChanged()

    internal suspend fun selectScope(scope: DiscoveryScope, recordOpen: (MutablePreferences) -> Unit) {
        store.edit { prefs ->
            if (prefs.allowsDiscoveryWrite(scope)) {
                prefs[SCOPE] = json.encodeToString(scope)
                recordOpen(prefs)
            }
        }
    }

    suspend fun setInterest(interest: DiscoveryInterest) {
        store.edit { prefs ->
            if (prefs.allowsDiscoveryWrite(interest.scope)) prefs[INTEREST] = json.encodeToString(interest)
        }
    }

    suspend fun setInterestEnabled(enabled: Boolean) = editInterest { it.copy(enabled = enabled) }

    suspend fun clearInterest() = editInterest { null }

    private suspend fun editInterest(transform: (DiscoveryInterest) -> DiscoveryInterest?) {
        store.edit { prefs ->
            val current = prefs.read<DiscoveryInterest>(INTEREST) ?: return@edit
            if (!prefs.allowsDiscoveryWrite(current.scope)) return@edit
            val next = transform(current)
            if (next == null) prefs.remove(INTEREST) else prefs[INTEREST] = json.encodeToString(next)
        }
    }

    private fun Preferences.allowsDiscoveryWrite(scope: DiscoveryScope): Boolean =
        this[Keys.INCOGNITO_MODE] != true && scope.siteId.value !in this[Keys.INCOGNITO_SITE_IDS].orEmpty() &&
            scope.siteId.value !in this[Keys.HIDDEN_SITE_IDS].orEmpty()

    private inline fun <reified T> Preferences.read(key: Preferences.Key<String>): T? {
        val value = this[key] ?: return null
        return try {
            json.decodeFromString<T>(value)
        } catch (error: SerializationException) {
            RavenLog.w("DiscoverySettings", "Invalid local discovery setting (${error.javaClass.simpleName})")
            null
        }
    }

    private companion object {
        val SCOPE = stringPreferencesKey("discovery_scope")
        val INTEREST = stringPreferencesKey("discovery_interest")
        val json = RavenTypeConverters.json
    }
}
