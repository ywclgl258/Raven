package com.raven.app.feature.browse

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.raven.app.core.database.domain.LikeRecommendationEngine
import com.raven.app.core.model.LibraryTagPreference
import com.raven.app.core.model.LikedTagWeight
import com.raven.app.core.model.TagRef
import java.io.IOException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

/** 保留原 `library_taste` 存储名，从鸦巢迁入发现页后用户已保存的标签偏好无损继承。 */
private val Context.libraryTasteStore by preferencesDataStore("library_taste")

class ExploreTastePreferences(context: Context) {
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
