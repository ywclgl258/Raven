package com.raven.app.core.database.datastore

import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferencesFileSerializer
import androidx.datastore.preferences.core.emptyPreferences
import com.raven.app.core.common.log.RavenLog
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Each application singleton owns one store per file. */
fun atomicPreferencesDataStore(
    file: File,
    publishFile: (File, File) -> Unit,
): DataStore<Preferences> = object : DataStore<Preferences> {
    private val mutex = Mutex()
    private var loaded: MutableStateFlow<Preferences>? = null

    private suspend fun state(): MutableStateFlow<Preferences> {
        loaded?.let { return it }
        val initial = try {
            file.inputStream().use { PreferencesFileSerializer.readFrom(it) }
        } catch (error: FileNotFoundException) {
            if (file.exists()) throw error
            emptyPreferences()
        } catch (error: CorruptionException) {
            RavenLog.w("AtomicPreferences", "Ignoring corrupt ${file.name}", error)
            emptyPreferences()
        }
        return MutableStateFlow(initial).also { loaded = it }
    }

    override val data: Flow<Preferences> = flow {
        val current = withContext(Dispatchers.IO) { mutex.withLock { state() } }
        emitAll(current)
    }

    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val current = state()
                val next = transform(current.value).toPreferences()
                if (next == current.value) return@withLock current.value
                publish(next)
                current.value = next
                next
            }
        }

    private suspend fun publish(next: Preferences) {
        val dir = file.absoluteFile.parentFile ?: throw IOException("Missing preferences directory")
        if (!dir.mkdirs() && !dir.isDirectory) throw IOException("Cannot create preferences directory")
        val temp = File(dir, "${file.name}.tmp")
        try {
            temp.outputStream().use { output ->
                PreferencesFileSerializer.writeTo(next, output)
                output.fd.sync()
            }
            publishFile(temp, file)
        } finally {
            temp.delete()
        }
    }
}
