package com.raven.app.v2

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import coil3.ImageLoader
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.datastore.SettingsDataStore
import com.raven.app.core.media.playback.LegacyMedia3OfflineBridge
import com.raven.app.core.media.playback.ProxyLoopbackDataSourceFactory
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.network.RavenOkHttpPool
import com.raven.app.core.network.executeExternalPublicGet
import com.raven.app.core.security.VaultCipher
import com.raven.app.shared.bridge.RavenCoreBridge
import com.raven.app.shared.browse.image.BridgeImagePostProcessor
import com.raven.app.shared.browse.image.RavenImageBytesLoader
import com.raven.app.shared.browse.image.buildRavenImageLoader
import com.raven.app.shared.browse.model.BrowseMediaKind
import com.raven.app.shared.browse.model.BrowseSiteTab
import com.raven.app.shared.ui.RavenLazyPluginCatalog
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
            mediaHttpClient = okHttpPool.lanClient,
            legacyOfflineBridge = legacyOfflineBridge,
        )
        return AndroidMedia3PlayerPort(
            context = context.applicationContext,
            mediaSourceFactory = factory,
            onRequestPip = onRequestPip,
        )
    }
    private val initMutex = Mutex()
    private val pluginLoadMutex = Mutex()
    private val _state = MutableStateFlow<AndroidV2RuntimeState>(AndroidV2RuntimeState.Idle)
    val state: StateFlow<AndroidV2RuntimeState> = _state.asStateFlow()
    private var activeBridge: RavenCoreBridge? = null
    private var availableSites: List<BrowseSiteTab> = emptyList()

    fun buildLazyPluginCatalog(): RavenLazyPluginCatalog = RavenLazyPluginCatalog(
        sites = availableSites,
        ensureLoaded = ::ensurePluginLoaded,
    )

    suspend fun ensurePluginLoaded(siteId: String) = pluginLoadMutex.withLock {
        val bridge = activeBridge ?: return@withLock
        syncSystemProxy(bridge)
        if (bridge.listPlugins().any { it.id == siteId }) return@withLock
        withContext(dispatchers.io) {
            val fileCandidate = File(context.filesDir, "v2-plugins/$siteId.wasm")
            val bytes = when {
                fileCandidate.isFile -> fileCandidate.readBytes()
                else -> runCatching {
                    context.assets.open("v2-plugins/$siteId.wasm").use { it.readBytes() }
                }.getOrNull()
            } ?: return@withContext
            try {
                bridge.loadWasmPlugin(bytes)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                RavenLog.w(TAG, "Failed to lazy-load WASM plugin $siteId", e)
            }
        }
    }

    suspend fun initializeIfNeeded(): AndroidV2RuntimeState = initMutex.withLock {
        val current = _state.value
        if (current is AndroidV2RuntimeState.Ready) return current

        return withContext(dispatchers.io) {
            try {
                val dbFile = context.getDatabasePath("raven-v2.db").also { it.parentFile?.mkdirs() }
                val vaultPort = VaultCipherOsVaultPort(vaultCipher)
                val bridge = RavenCoreBridge.open(dbFile.absolutePath, vaultPort)
                syncSystemProxy(bridge)

                val legacyPrefsFile = File(context.filesDir, "datastore/${SettingsDataStore.FILE_NAME}.preferences_pb")
                val report = LegacyDataStoreImporter.importIfNeeded(
                    preferencesFile = legacyPrefsFile,
                    dataStore = legacyDataStore,
                    sink = bridge.asLegacySettingsSink(),
                )
                RavenLog.i(TAG, "LegacyDataStore migration complete: $report")

                availableSites = discoverAvailableSites()
                activeBridge = bridge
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

    private fun discoverAvailableSites(): List<BrowseSiteTab> {
        val discoveredIds = linkedSetOf<String>()
        val overrideDir = File(context.filesDir, "v2-plugins")
        overrideDir.listFiles { file -> file.isFile && file.extension == "wasm" }
            ?.sortedBy(File::getName)
            ?.forEach { discoveredIds += it.nameWithoutExtension }
        runCatching { context.assets.list("v2-plugins").orEmpty() }
            .onFailure { RavenLog.w(TAG, "Unable to list bundled v2-plugins assets", it) }
            .getOrDefault(emptyArray())
            .filter { it.endsWith(".wasm") }
            .sorted()
            .forEach { discoveredIds += it.removeSuffix(".wasm") }
        val kindBySiteId: Map<String, BrowseMediaKind> = buildMap {
            SiteId.VIDEO_SITES.forEach { put(it.value, BrowseMediaKind.VIDEO) }
            SiteId.COMIC_SITES.forEach { put(it.value, BrowseMediaKind.COMIC) }
            SiteId.PHOTO_SITES.forEach { put(it.value, BrowseMediaKind.PHOTO) }
            SiteId.AUDIO_SITES.forEach { put(it.value, BrowseMediaKind.AUDIO) }
            SiteId.NOVEL_SITES.forEach { put(it.value, BrowseMediaKind.NOVEL) }
        }
        return discoveredIds.map { siteId ->
            BrowseSiteTab(
                id = siteId,
                name = SITE_DISPLAY_NAMES[siteId] ?: siteId,
                primaryKind = kindBySiteId[siteId] ?: BrowseMediaKind.COMIC,
            )
        }
    }

    private fun syncSystemProxy(bridge: RavenCoreBridge) {
        try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val proxyInfo = cm?.defaultProxy
            val host = proxyInfo?.host?.trim().takeIf { !it.isNullOrEmpty() }
                ?: System.getProperty("http.proxyHost")?.trim().takeIf { !it.isNullOrEmpty() }
            val port = proxyInfo?.port?.takeIf { it > 0 }
                ?: System.getProperty("http.proxyPort")?.toIntOrNull()?.takeIf { it > 0 }
            val bypassHosts = proxyInfo?.exclusionList?.toList().orEmpty()
                .map(String::trim)
                .filter(String::isNotEmpty)
            if (host != null && port != null) {
                bridge.setSystemProxy("http://$host:$port", bypassHosts)
            } else {
                bridge.setSystemProxy(null, emptyList())
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            RavenLog.w(TAG, "Failed to sync Android system proxy to Rust core", e)
        }
    }

    private fun buildAndroidImageLoader(bridge: RavenCoreBridge): ImageLoader {
        val bytesLoader = RavenImageBytesLoader { request ->
            withContext(dispatchers.io) {
                val builder = Request.Builder().url(request.url).get()
                var hasUserAgent = false
                request.headers.forEach { (k, v) ->
                    if (k.equals("User-Agent", ignoreCase = true)) hasUserAgent = true
                    builder.header(k, v)
                }
                if (!hasUserAgent) {
                    builder.header("User-Agent", SiteNetworkProfile.DEFAULT_MOBILE_UA)
                }
                executeExternalPublicGet(okHttpPool.externalApiClient, builder.build()) { response ->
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

        private val SITE_DISPLAY_NAMES: Map<String, String> = mapOf(
            "ehentai" to "E-Hentai",
            "exhentai" to "ExHentai",
            "jmcomic" to "禁漫天堂",
            "hanime1" to "Hanime1",
            "asmr100" to "ASMR Online",
            "linovelib" to "哔哩轻小说",
            "nhentai" to "nhentai",
            "hitomi" to "Hitomi",
            "wnacg" to "绅士漫画",
            "mangacopy" to "拷贝漫画",
            "copynovel" to "拷贝轻小说",
            "4khd" to "4KHD",
            "4kup" to "4KUp",
            "everia" to "Everia",
            "buondua" to "Buondua",
            "cosblay" to "Cosblay",
            "cosplaytele" to "CosplayTele",
            "coswives" to "CosWives",
            "foamgirl" to "FoamGirl",
            "galleryepic" to "GalleryEpic",
            "xxcosplay" to "XXCosplay",
            "pixibb" to "Pixibb",
            "baozimh" to "包子漫画",
            "relamanhua" to "热辣漫画",
            "manwa2" to "漫蛙",
            "hipmh" to "HIP漫画",
            "guazimanhua" to "瓜子漫画",
            "r34v" to "Rule34Video",
            "iwara" to "Iwara",
            "missav" to "MissAV",
            "rouvideo" to "肉视频",
            "pornhub" to "Pornhub",
            "hohoj" to "Hohoj",
            "leakgallery" to "LeakGallery",
            "javmenu" to "JavMenu",
            "javguru" to "JavGuru",
            "cospie" to "CosPie",
            "xasiat" to "XAsiat",
            "huazidm" to "花子动漫",
            "mxfuns" to "MXFuns",
        )

        fun shouldUseV2Shell(intent: Intent?): Boolean =
            intent?.getBooleanExtra(EXTRA_USE_V2_SHELL, false) == true
    }
}
