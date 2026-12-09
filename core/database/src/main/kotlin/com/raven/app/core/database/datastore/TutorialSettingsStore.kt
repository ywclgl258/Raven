package com.raven.app.core.database.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import com.raven.app.core.database.datastore.SettingsKeys as Keys
import com.raven.app.core.database.datastore.SettingsSerialization.decodeStringSet
import com.raven.app.core.database.datastore.SettingsSerialization.encodeStringSet

/** Feature tutorial seen-state. */
class TutorialSettingsStore internal constructor(private val store: DataStore<Preferences>) {

    suspend fun setSiteSwitchTutorialSeen(seen: Boolean) = store.setPreference(Keys.SITE_SWITCH_TUTORIAL_SEEN, seen)

    suspend fun consumeSiteSwitchTutorial(): Boolean {
        var consumed = false
        store.edit { prefs ->
            if (prefs[Keys.SITE_SWITCH_TUTORIAL_SEEN] != true) {
                prefs[Keys.SITE_SWITCH_TUTORIAL_SEEN] = true
                consumed = true
            }
        }
        return consumed
    }

    suspend fun markTutorialSeen(tutorialId: String) {
        val clean = tutorialId.trim()
        if (clean.isEmpty()) return
        store.edit { prefs ->
            val current = decodeStringSet(prefs[Keys.SEEN_TUTORIALS])
            if (clean !in current) prefs[Keys.SEEN_TUTORIALS] = encodeStringSet(current + clean)
        }
    }

    suspend fun markTutorialsSeen(tutorialIds: Collection<String>) {
        val cleaned = tutorialIds.map(String::trim).filter(String::isNotEmpty)
        if (cleaned.isEmpty()) return
        store.edit { prefs ->
            val current = decodeStringSet(prefs[Keys.SEEN_TUTORIALS])
            prefs[Keys.SEEN_TUTORIALS] = encodeStringSet(current + cleaned)
        }
    }

    suspend fun resetAllTutorials() {
        store.edit { prefs ->
            prefs[Keys.SEEN_TUTORIALS] = ""
            prefs[Keys.SITE_SWITCH_TUTORIAL_SEEN] = false
        }
    }
}
