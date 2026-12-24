package com.raven.app.feature.browse

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferencesFileSerializer
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import com.raven.app.core.database.domain.LikeRecommendationEngine
import com.raven.app.core.media.storage.AtomicFiles
import com.raven.app.core.model.LibraryTagPreference
import com.raven.app.core.model.LikedTagWeight
import com.raven.app.core.model.TagRef
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Keep the original protobuf wire format and path, with one writer per process. */
private class TasteFile(private val file: File) {
    private val mutex = Mutex()
    private var loaded: MutableStateFlow<Preferences>? = null

    private suspend fun state(): MutableStateFlow<Preferences> {
        loaded?.let { return it }
        val initial = if (file.exists()) {
            file.inputStream().use { PreferencesFileSerializer.readFrom(it) }
        } else {
            emptyPreferences()
        }
        return MutableStateFlow(initial).also { loaded = it }
    }

    val data: Flow<Preferences> = flow {
        val current = withContext(Dispatchers.IO) { mutex.withLock { state() } }
        emitAll(current)
    }

    suspend fun edit(change: (MutablePreferences) -> Unit) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val current = state()
            val next = current.value.toMutablePreferences().also(change).toPreferences()
            if (next == current.value) return@withLock
            val dir = requireNotNull(file.parentFile)
            if (!dir.mkdirs() && !dir.isDirectory) throw IOException("Cannot create taste directory")
            val temp = File(dir, "${file.name}.tmp")
            try {
                temp.outputStream().use { output ->
                    PreferencesFileSerializer.writeTo(next, output)
                    output.fd.sync()
                }
                AtomicFiles.publish(temp, file)
                current.value = next
            } finally {
                temp.delete()
            }
        }
    }

    companion object {
        private val files = mutableMapOf<File, TasteFile>()

        @Synchronized
        fun forContext(context: Context): TasteFile {
            val file = context.applicationContext.preferencesDataStoreFile("library_taste")
            return files.getOrPut(file) { TasteFile(file) }
        }
    }
}

class ExploreTastePreferences private constructor(
    data: Flow<Preferences>,
    private val update: suspend ((MutablePreferences) -> Unit) -> Unit,
) {
    private constructor(file: TasteFile) : this(file.data, file::edit)

    constructor(context: Context) : this(TasteFile.forContext(context))

    constructor(store: DataStore<Preferences>) : this(store.data, { change -> store.edit { change(it) } })

    val adjustments: Flow<Map<String, LibraryTagPreference>> = data.catch { error ->
        if (error is IOException) emit(emptyPreferences()) else throw error
    }.map { prefs ->
        prefs.asMap().mapNotNull { (key, value) ->
            if (value == LibraryTagPreference.REDUCED.name) key.name to LibraryTagPreference.REDUCED else null
        }.toMap()
    }

    suspend fun set(tag: TagRef, adjustment: LibraryTagPreference) {
        val key = LikeRecommendationEngine.canonicalTagKey(tag)?.let(::stringPreferencesKey) ?: return
        update { prefs ->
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
