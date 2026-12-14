package com.raven.app

import android.content.Context
import android.os.Build
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.SiteId
import com.raven.app.core.network.HostPacer
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteSessionStore
import com.raven.app.core.sitespi.suspendRunCatching
import com.raven.app.feature.settings.SiteBaseCache
import com.raven.app.feature.settings.SiteCatalogSyncer
import dalvik.system.DexClassLoader
import dalvik.system.InMemoryDexClassLoader
import java.nio.ByteBuffer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import okhttp3.OkHttpClient

internal enum class SiteStartup {
    LOADING, FAILED, READY, OFFLINE;

    val pending get() = this == LOADING || this == FAILED
}

internal class SiteBootstrap(
    private val context: Context,
    private val registry: SiteRegistry,
    private val http: HttpClientAdapter,
    private val sessions: SiteSessionStore,
    client: OkHttpClient,
    pacer: HostPacer,
    private val isPrivate: suspend (SiteId) -> Boolean,
) {
    private val cache = SiteBaseCache(
        client, pacer, context.noBackupFilesDir.resolve("site-base"), BuildConfig.SITE_BASE_SHA256,
    )
    private val declarations = androidx.datastore.preferences.core.PreferenceDataStoreFactory.create {
        context.cacheDir.resolve("album-counts.preferences_pb")
    }
    private val startup = MutableStateFlow(SiteStartup.LOADING)
    val state = startup.asStateFlow()
    private lateinit var bridge: Class<*>

    fun retry() = startup.compareAndSet(SiteStartup.FAILED, SiteStartup.LOADING)
    fun offline() = startup.compareAndSet(SiteStartup.FAILED, SiteStartup.OFFLINE)
    suspend fun awaitNavigation() = state.first { !it.pending }

    /** Called once by the application on IO. No UI or background job sees a partial list. */
    suspend fun start(catalog: SiteCatalogSyncer) {
        while (startup.first { it != SiteStartup.FAILED } == SiteStartup.LOADING) {
            val result = suspendRunCatching { install() }
            if (result.isSuccess) {
                suspendRunCatching { catalog.restore() }
                    .onFailure { RavenLog.w("SiteBootstrap", "Cannot restore signed catalog", it) }
                startup.value = SiteStartup.READY
                return
            }
            RavenLog.w("SiteBootstrap", "Cannot load verified site base", result.exceptionOrNull())
            startup.value = SiteStartup.FAILED
        }
    }

    private suspend fun install() {
        val bytes = cache.verifiedBytes()
        val loader = if (Build.VERSION.SDK_INT >= 26) {
            InMemoryDexClassLoader(ByteBuffer.wrap(bytes), context.classLoader)
        } else {
            DexClassLoader(cache.file.path, context.codeCacheDir.path, null, context.classLoader)
        }
        bridge = loader.loadClass("com.raven.app.tools.sitecanary.SiteBase")
        check(bridge.classLoader === loader)
        val method = bridge.getMethod("create", HttpClientAdapter::class.java, SiteSessionStore::class.java)
        val plugins = (method.invoke(null, http, sessions) as List<*>).map { it as SitePlugin }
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
}
