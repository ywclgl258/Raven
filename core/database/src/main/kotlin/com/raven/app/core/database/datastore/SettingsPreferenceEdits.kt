package com.raven.app.core.database.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import com.raven.app.core.database.datastore.SettingsKeys as Keys
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.SiteId

/** Shared preference writes and edits reused by the capability stores and the portable backup restore path. */
internal suspend fun <T> DataStore<Preferences>.setPreference(key: Preferences.Key<T>, value: T) {
    edit { prefs -> prefs[key] = value }
}

internal fun MutablePreferences.writeSiteLanguage(siteId: SiteId, language: ComicLanguage) {
    val key = Keys.siteLanguage(siteId)
    if (language == ComicLanguage.ALL) remove(key) else this[key] = language.name
}

internal fun MutablePreferences.mergeHiddenSites(hiddenSites: Collection<SiteId>) {
    this[Keys.HIDDEN_SITE_IDS] = this[Keys.HIDDEN_SITE_IDS].orEmpty() + hiddenSites.map { it.value }
}
