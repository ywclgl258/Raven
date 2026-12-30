package com.raven.app

import android.content.Context
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.datastore.atomicPreferencesDataStore
import com.raven.app.core.media.storage.AtomicFiles
import com.raven.app.core.model.SiteId
import com.raven.app.core.network.HostPacer
import com.raven.app.core.sitespi.AccountReadPlugin
import com.raven.app.core.sitespi.AccountReadSpec
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteSessionStore
import com.raven.app.core.sitespi.suspendRunCatching
import com.raven.app.feature.settings.SiteBaseCache
import com.raven.app.feature.settings.SiteCatalogSyncer
import dalvik.system.DexClassLoader
import kotlinx.serialization.json.Json
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import com.raven.app.core.network.RavenHttpClient

internal enum class SiteStartup {
    LOADING, FAILED, READY, OFFLINE;

    val pending get() = this == LOADING || this == FAILED
}

internal class SiteBootstrap(
    private val context: Context,
    private val registry: SiteRegistry,
    private val http: HttpClientAdapter,
    private val sessions: SiteSessionStore,
    client: RavenHttpClient,
    pacer: HostPacer,
    private val isPrivate: suspend (SiteId) -> Boolean,
) {
    private val localDebugBase = BuildConfig.DEBUG && BuildConfig.RUST_PLUGINS
    private val cache by lazy {
        val digest = if (localDebugBase) {
            context.assets.open("rust-sites/sha256.txt").bufferedReader().use { it.readText().trim() }
        } else {
            BuildConfig.SITE_BASE_SHA256
        }
        SiteBaseCache(client, pacer, context.noBackupFilesDir.resolve("site-base"), digest)
    }
    private val declarations = atomicPreferencesDataStore(
        context.cacheDir.resolve("album-counts.preferences_pb"),
        AtomicFiles::publish,
    )
    private val startup = MutableStateFlow(SiteStartup.LOADING)
    val state = startup.asStateFlow()
    private lateinit var bridge: Class<*>

    fun retry() = startup.compareAndSet(SiteStartup.FAILED, SiteStartup.LOADING)
    fun offline() = startup.compareAndSet(SiteStartup.FAILED, SiteStartup.OFFLINE)
    suspend fun awaitNavigation() = state.first { !it.pending }

    /** The application owns one loader. A failed catalog can be retried without retaining an Activity. */
    suspend fun start(catalog: () -> SiteCatalogSyncer) {
        while (startup.first { it != SiteStartup.FAILED } == SiteStartup.LOADING) {
            val result = suspendRunCatching {
                val syncer = catalog()
                install()
                suspendRunCatching { syncer.restore() }
                    .onFailure { RavenLog.w("SiteBootstrap", "Cannot restore signed catalog", it) }
            }
            if (result.isSuccess) {
                startup.value = SiteStartup.READY
                return
            }
            RavenLog.w("SiteBootstrap", "Cannot load verified site base", result.exceptionOrNull())
            startup.value = SiteStartup.FAILED
        }
    }

    private suspend fun install() {
        // Loading the pinned, read-only file by path lets ART's background dexopt compile the site
        // code; an in-memory copy is interpreted/JIT-compiled from scratch on every launch.
        val verified = if (localDebugBase) {
            cache.verifiedFile { context.assets.open("rust-sites/classes.dex").use { it.readBytes() } }
        } else {
            cache.verifiedFile()
        }
        val loader = DexClassLoader(verified.path, context.codeCacheDir.path, null, context.classLoader)
        bridge = loader.loadClass("com.raven.app.tools.sitecanary.SiteBase")
        check(bridge.classLoader === loader)
        val plugins = context.installAccountReads(verifiedBasePlugins(bridge, http, sessions))
        plugins.forEach { plugin ->
            plugin.gallerySource?.imageCounts?.let { counts ->
                attachAlbumCounts(counts, plugin.id, declarations) { isPrivate(plugin.id) }
            }
        }
        registry.installBase(plugins)
    }

    fun loadRule(id: SiteId, bytes: ByteArray): SitePlugin {
        val method = bridge.getMethod("rule", String::class.java, ByteArray::class.java, HttpClientAdapter::class.java)
        return method.invoke(null, id.value, bytes, http) as SitePlugin
    }

    fun loadRustRule(id: SiteId, bytes: ByteArray): SitePlugin {
        val method = try {
            bridge.getMethod("rustRule", String::class.java, ByteArray::class.java, HttpClientAdapter::class.java)
        } catch (error: NoSuchMethodException) {
            throw IllegalStateException("Pinned site base does not support rust-rules", error)
        }
        return method.invoke(null, id.value, bytes, http) as SitePlugin
    }
}

/** Only the signed APK can introduce a new private endpoint or filter parameter. */
internal fun Context.installAccountReads(plugins: List<SitePlugin>): List<SitePlugin> {
    val reads = assets.open("account-reads.json").bufferedReader().use {
        Json.decodeFromString<Map<String, AccountReadSpec>>(it.readText())
    }
    return plugins.map { plugin ->
        reads[plugin.id.value]?.takeIf { plugin.id.isLive }?.let { AccountReadPlugin(plugin, it) } ?: plugin
    }
}

/** The pinned pre-freeze DEX builds its list from the host's ALL_LIVE. Its factory omits
 * Cospie on a newer host even though the verified DEX still contains the implementation. */
internal fun verifiedBasePlugins(
    bridge: Class<*>,
    http: HttpClientAdapter,
    sessions: SiteSessionStore,
): List<SitePlugin> {
    val method = bridge.getMethod("create", HttpClientAdapter::class.java, SiteSessionStore::class.java)
    val plugins = (method.invoke(null, http, sessions) as List<*>).map { it as SitePlugin }
    if (plugins.map { it.id } != SiteId.ALL_LIVE + SiteId.RETIRED_COSERSLOVE) return plugins
    val type = requireNotNull(bridge.classLoader).loadClass("com.raven.app.sites.video.CospieSitePlugin")
    check(type.classLoader === bridge.classLoader)
    val legacy = type.asSubclass(SitePlugin::class.java)
        .getConstructor(HttpClientAdapter::class.java, SiteSessionStore::class.java)
        .newInstance(http, sessions)
    check(legacy.id == SiteId.COSPIE)
    return plugins + legacy
}
