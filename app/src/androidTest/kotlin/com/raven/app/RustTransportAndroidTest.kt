package com.raven.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.raven.app.core.common.RustParsers
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.model.SiteId
import com.raven.app.core.network.RavenOkHttpPool
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.feature.settings.SiteBaseCache
import dalvik.system.DexClassLoader
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

@RunWith(AndroidJUnit4::class)
class RustTransportAndroidTest {
    private val koin get() = GlobalContext.get()

    @Test
    fun pinnedBasePreservesFrozenVideoRecords() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val cache = SiteBaseCache(
            koin.get<RavenOkHttpPool>().externalDownloadClient, koin.get(),
            context.noBackupFilesDir.resolve("site-base"), BuildConfig.SITE_BASE_SHA256,
        )
        assumeTrue("Requires the verified pinned base in the debug cache", cache.file.isFile)
        val verified = cache.verifiedFile()
        val loader = DexClassLoader(verified.path, context.codeCacheDir.path, null, context.classLoader)
        val bridge = loader.loadClass("com.raven.app.tools.sitecanary.SiteBase")
        check(bridge.classLoader === loader)
        val plugins = verifiedBasePlugins(bridge, object : HttpClientAdapter {
            override suspend fun execute(request: SiteHttpRequest): Nothing = error("Metadata cannot fetch pages")
        }, InMemorySiteSessionStore())
        val registry = SiteRegistry(emptyList())
        registry.installBase(plugins)
        assertEquals(SiteId.ALL_LIVE, registry.allPlugins().map { it.id })
        assertNull(registry.get(SiteId.COSPIE))
        assertNull(registry.findForHost("cospie.xyz"))
        assertNotNull(registry.record(SiteId.COSPIE)?.videoSource)
    }

    @Test
    fun publicPageOpensANativeConnection() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("ravenPublicTransport").toBoolean())
        check(withTimeout(60_000) { koin.get<SiteBootstrap>().awaitNavigation() } == SiteStartup.READY)
        val id = SiteId.EHENTAI
        check(koin.get<PrivateLibraryAccess>().current(includeUnlocked = false).allowsSite(id))
        val host = requireNotNull(koin.get<SiteRegistry>().get(id)).descriptor.defaultHost
        val before = checkNotNull(RustParsers.operationCounts())[811]?.first ?: 0
        val metrics = NativeDeviceMetrics()
        try {
            val result = koin.get<HttpClientAdapter>().execute(
                SiteHttpRequest(
                    url = "https://$host/", siteId = id, allowCookies = false, allowCache = false,
                    followRedirects = false, allowRetry = false,
                ),
            )
            assertTrue(result.code in 200..399)
            assertTrue(result.body.isNotEmpty())
            assertTrue((checkNotNull(RustParsers.operationCounts())[811]?.first ?: 0) > before)
        } finally {
            metrics.report()
        }
    }
}
