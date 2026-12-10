package com.raven.app.feature.browse

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.raven.app.core.database.domain.LikeRecommendationEngine
import com.raven.app.core.model.LibraryTagPreference
import com.raven.app.core.model.LikedTagWeight
import com.raven.app.core.model.TagRef
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

/** 保留原 `library_taste` 存储名以延续已保存的推荐权重。 */
private val Context.libraryTasteStore by preferencesDataStore("library_taste")

/**
 * Endpoint-side tag weight adjustments.
 *
 * The store is injected so tests can supply an in-memory one; the adjustments flow then emits
 * without touching the file system, which keeps the composed recommendation state observable.
 */
class ExploreTastePreferences(
    private val store: DataStore<Preferences>,
) {
    constructor(context: Context) : this(context.applicationContext.libraryTasteStore)

    val adjustments: Flow<Map<String, LibraryTagPreference>> = store.data.catch { error ->
        if (error is IOException) emit(emptyPreferences()) else throw error
    }.map { prefs ->
        prefs.asMap().mapNotNull { (key, value) ->
            if (value == LibraryTagPreference.REDUCED.name) key.name to LibraryTagPreference.REDUCED else null
        }.toMap()
    }

    suspend fun set(tag: TagRef, adjustment: LibraryTagPreference) {
        val key = LikeRecommendationEngine.canonicalTagKey(tag)?.let(::stringPreferencesKey) ?: return
        store.edit { prefs ->
            if (adjustment == LibraryTagPreference.REDUCED) prefs[key] = adjustment.name
            else prefs.remove(key)
        }
    }
}

internal fun adjustedLibraryTagWeights(
    weights: List<LikedTagWeight>,
    adjustments: Map<String, LibraryTagPreference>,
): List<LikedTagWeight> = weights.map { entry ->
    if (adjustments[LikeRecommendationEngine.canonicalTagKey(entry.tag)] == LibraryTagPreference.REDUCED) {
        val multiplier = LibraryTagPreference.REDUCED.multiplier
        entry.copy(weight = entry.weight * multiplier, normalizedWeight = entry.normalizedWeight * multiplier.toFloat())
    } else {
        entry
    }
}.sortedByDescending { it.weight }
