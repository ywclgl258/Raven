package com.raven.app.v2

import android.content.Context
import android.content.Intent
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import coil3.ImageLoader
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.datastore.SettingsDataStore
import com.raven.app.core.media.playback.LegacyMedia3OfflineBridge
import com.raven.app.core.media.playback.ProxyLoopbackDataSourceFactory
import com.raven.app.core.network.RavenOkHttpPool
import com.raven.app.core.security.VaultCipher
import com.raven.app.shared.bridge.RavenCoreBridge
import com.raven.app.shared.browse.image.BridgeImagePostProcessor
import com.raven.app.shared.browse.image.RavenImageBytesLoader
import com.raven.app.shared.browse.image.buildRavenImageLoader
import com.raven.app.v2.player.AndroidMedia3PlayerPort
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Request

/** Lifecycle state exposed by [AndroidRavenV2Runtime] to [RavenV2AndroidHost]. */
sealed interface AndroidV2RuntimeState {
    data object Idle : AndroidV2RuntimeState

    data class Ready(
        val bridge: RavenCoreBridge,
        val imageLoader: ImageLoader,
        val migrationReport: LegacyDataStoreMigrationReport,
        val proxyPort: Int?,
    ) : AndroidV2RuntimeState

    data class Unavailable(val reason: String) : AndroidV2RuntimeState
}

/**
 * Lazy Android runtime owning the shared Rust `RavenCoreBridge`, one-shot idempotent
 * [LegacyDataStoreImporter], staged `.wasm` plugins, loopback media proxy, and Coil 3 loader.
 *
 * Never constructs a second `DataStore<Preferences>` instance; reuses the existing Koin singleton.
 */
class AndroidRavenV2Runtime(
    private val context: Context,
    private val vaultCipher: VaultCipher,
    private val legacyDataStore: DataStore<Preferences>,
    private val okHttpPool: RavenOkHttpPool,
    private val legacyOfflineBridge: LegacyMedia3OfflineBridge,
    private val dispatchers: AppDispatchers,
) {
    fun createPlayerPort(onRequestPip: (() -> Unit)? = null): AndroidMedia3PlayerPort {
        val factory = ProxyLoopbackDataSourceFactory(
            context = context.applicationContext,
            mediaHttpClient = okHttpPool.mediaClient,
            legacyOfflineBridge = legacyOfflineBridge,
        )
        return AndroidMedia3PlayerPort(
            context = context.applicationContext,
            mediaSourceFactory = factory,
            onRequestPip = onRequestPip,
        )
    }
    private val initMutex = Mutex()
    private val _state = MutableStateFlow<AndroidV2RuntimeState>(AndroidV2RuntimeState.Idle)
    val state: StateFlow<AndroidV2RuntimeState> = _state.asStateFlow()

    suspend fun initializeIfNeeded(): AndroidV2RuntimeState = initMutex.withLock {
        val current = _state.value
        if (current is AndroidV2RuntimeState.Ready) return current

        return withContext(dispatchers.io) {
            try {
                val dbFile = context.getDatabasePath("raven.db").also { it.parentFile?.mkdirs() }
                val vaultPort = VaultCipherOsVaultPort(vaultCipher)
                val bridge = RavenCoreBridge.open(dbFile.absolutePath, vaultPort)

                val legacyPrefsFile = File(context.filesDir, "datastore/${SettingsDataStore.FILE_NAME}.preferences_pb")
                val report = LegacyDataStoreImporter.importIfNeeded(
                    preferencesFile = legacyPrefsFile,
                    dataStore = legacyDataStore,
                    sink = bridge.asLegacySettingsSink(),
                )
                RavenLog.i(TAG, "LegacyDataStore migration complete: $report")

                loadStagedPlugins(bridge, File(context.filesDir, "v2-plugins"))
                val proxyStatus = bridge.startMediaProxy()
                val proxyPort = proxyStatus.port.takeIf { proxyStatus.running }
                val imageLoader = buildAndroidImageLoader(bridge)

                val ready = AndroidV2RuntimeState.Ready(
                    bridge = bridge,
                    imageLoader = imageLoader,
                    migrationReport = report,
                    proxyPort = proxyPort,
                )
                _state.value = ready
                ready
            } catch (ce: CancellationException) {
                throw ce
            } catch (ule: UnsatisfiedLinkError) {
                val reason = "libraven_core.so unavailable: ${ule.message}"
                RavenLog.w(TAG, reason, ule)
                AndroidV2RuntimeState.Unavailable(reason).also { _state.value = it }
            } catch (e: Exception) {
                val reason = e.message ?: e::class.simpleName.orEmpty()
                RavenLog.w(TAG, "Failed to initialize AndroidRavenV2Runtime: $reason", e)
                AndroidV2RuntimeState.Unavailable(reason).also { _state.value = it }
            }
        }
    }

    private suspend fun loadStagedPlugins(bridge: RavenCoreBridge, pluginDir: File) {
        if (!pluginDir.isDirectory) return
        val loadedIds = bridge.listPlugins().mapTo(mutableSetOf()) { it.id }
        val wasmFiles = pluginDir.listFiles { file -> file.isFile && file.extension == "wasm" } ?: return
        for (wasmFile in wasmFiles.sortedBy(File::getName)) {
            if (wasmFile.nameWithoutExtension in loadedIds) continue
            try {
                bridge.loadWasmPlugin(wasmFile.readBytes())
                loadedIds += wasmFile.nameWithoutExtension
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                RavenLog.w(TAG, "Skipping staged WASM plugin ${wasmFile.name}", e)
            }
        }
    }

    private fun buildAndroidImageLoader(bridge: RavenCoreBridge): ImageLoader {
        val bytesLoader = RavenImageBytesLoader { request ->
            withContext(dispatchers.io) {
                val builder = Request.Builder().url(request.url).get()
                request.headers.forEach { (k, v) -> builder.header(k, v) }
                okHttpPool.externalApiClient.newCall(builder.build()).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IOException("Image request failed (${response.code}) for ${request.url}")
                    }
                    response.body.bytes()
                }
            }
        }
        return buildRavenImageLoader(
            context = context.applicationContext,
            loader = bytesLoader,
            postProcessor = BridgeImagePostProcessor(bridge),
        )
    }

    companion object {
        private const val TAG = "AndroidRavenV2Runtime"
        const val EXTRA_USE_V2_SHELL: String = "com.raven.app.EXTRA_V2_SHELL"

        fun shouldUseV2Shell(intent: Intent?): Boolean =
            intent?.getBooleanExtra(EXTRA_USE_V2_SHELL, false) == true
    }
}
