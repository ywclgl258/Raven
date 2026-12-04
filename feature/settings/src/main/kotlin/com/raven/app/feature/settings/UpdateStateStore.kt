package com.raven.app.feature.settings

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.DefaultAppDispatchers
import java.io.File
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class PersistedUpdateState(
    val lastCheckedAtMs: Long = 0L,
    val pendingTag: String? = null,
    val pendingReleaseId: Long = 0L,
    val pendingAssetId: Long = 0L,
    val pendingSizeBytes: Long = 0L,
    val pendingSha256: String? = null,
)

/** Metadata store for check throttling and verified pending APK tracking. */
interface UpdateStateStore {
    suspend fun read(): PersistedUpdateState
    suspend fun write(state: PersistedUpdateState)
}

class FileUpdateStateStore(
    private val stateFile: File,
    private val dispatchers: AppDispatchers = DefaultAppDispatchers(),
) : UpdateStateStore {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    override suspend fun read(): PersistedUpdateState = withContext(dispatchers.io) {
        runCatching {
            if (!stateFile.isFile || stateFile.length() !in 1L..MAX_STATE_BYTES) {
                PersistedUpdateState()
            } else {
                json.decodeFromString(PersistedUpdateState.serializer(), stateFile.readText())
            }
        }.getOrDefault(PersistedUpdateState())
    }

    override suspend fun write(state: PersistedUpdateState) = withContext(dispatchers.io) {
        val parent = stateFile.parentFile ?: return@withContext
        if (!parent.isDirectory) parent.mkdirs()
        val temp = File(parent, "${stateFile.name}.${System.nanoTime()}.part")
        try {
            temp.writeText(json.encodeToString(PersistedUpdateState.serializer(), state))
            if (!temp.renameTo(stateFile)) {
                if (stateFile.exists()) stateFile.delete()
                temp.renameTo(stateFile)
            }
        } finally {
            temp.delete()
        }
    }

    companion object {
        private const val MAX_STATE_BYTES: Long = 64L * 1024L
    }
}
