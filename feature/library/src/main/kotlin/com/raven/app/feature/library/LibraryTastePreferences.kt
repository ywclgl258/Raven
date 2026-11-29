package com.raven.app.feature.library

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.raven.app.core.database.domain.LikeRecommendationEngine
import com.raven.app.core.model.LikedTagWeight
import com.raven.app.core.model.TagRef
import java.io.IOException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

private val Context.libraryTasteStore by preferencesDataStore("library_taste")

enum class LibraryTagPreference(val multiplier: Double) {
    DEFAULT(1.0),
    REDUCED(0.5),
    BLOCKED(0.0),
}

class LibraryTastePreferences(context: Context) {
    private val store = context.applicationContext.libraryTasteStore
    val adjustments = store.data.catch { error ->
        if (error is IOException) emit(emptyPreferences()) else throw error
    }.map { prefs ->
        prefs.asMap().mapNotNull { (key, value) ->
            val adjustment = LibraryTagPreference.entries.firstOrNull { it.name == value }
            adjustment?.let { key.name to it }
        }.toMap()
    }

    suspend fun set(tag: TagRef, adjustment: LibraryTagPreference) {
        val key = LikeRecommendationEngine.canonicalTagKey(tag)?.let(::stringPreferencesKey) ?: return
        store.edit { prefs ->
            if (adjustment == LibraryTagPreference.DEFAULT) prefs.remove(key)
            else prefs[key] = adjustment.name
        }
    }
}

internal fun adjustedLibraryTagWeights(
    weights: List<LikedTagWeight>,
    adjustments: Map<String, LibraryTagPreference>,
): List<LikedTagWeight> = weights.map { entry ->
    val adjustment = adjustments[LikeRecommendationEngine.canonicalTagKey(entry.tag)]
    val multiplier = adjustment?.multiplier ?: 1.0
    entry.copy(
        weight = entry.weight * multiplier,
        normalizedWeight = entry.normalizedWeight * multiplier.toFloat(),
    )
}.sortedByDescending { it.weight }

internal fun isBlockedLibraryTag(tag: TagRef, adjustments: Map<String, LibraryTagPreference>): Boolean =
    adjustments[LikeRecommendationEngine.canonicalTagKey(tag)] == LibraryTagPreference.BLOCKED
