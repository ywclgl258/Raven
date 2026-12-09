package com.raven.app.sites.novel

import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SitePlugin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.koin.dsl.koinApplication
import org.koin.dsl.module

/** Verifies the Koin module wiring for the two novel plugins without touching Android or network. */
class NovelSitesModuleTest {

    private val stubHttp = module {
        single<HttpClientAdapter> {
            object : HttpClientAdapter {
                override suspend fun execute(request: SiteHttpRequest) =
                    SiteHttpResponse(code = 200, finalUrl = request.url, body = ByteArray(0))
            }
        }
    }

    @Test
    fun `novel module resolves exactly one plugin per novel site with novel descriptors`() {
        val koin = koinApplication {
            modules(stubHttp, novelSitesModule)
        }
        try {
            val plugins = koin.koin.getAll<SitePlugin>()
            assertEquals(3, plugins.size)
            assertEquals(setOf(SiteId.LINOVELIB, SiteId.COPYNOVEL, SiteId.SFACG), plugins.map { it.id }.toSet())
            assertEquals(plugins.size, plugins.map { it.id }.toSet().size)
            plugins.forEach { plugin ->
                assertEquals(MediaKind.NOVEL, plugin.descriptor.primaryKind)
                assertEquals(setOf(MediaKind.NOVEL), plugin.descriptor.supportedKinds)
            }
            assertTrue(plugins.single { it.id == SiteId.LINOVELIB } is LinovelibSitePlugin)
            assertTrue(plugins.single { it.id == SiteId.COPYNOVEL } is CopynovelSitePlugin)
            assertTrue(plugins.single { it.id == SiteId.SFACG } is SfacgSitePlugin)
        } finally {
            koin.close()
        }
    }

    @Test
    fun `copynovel plugin resolves without an optional session store`() {
        val koin = koinApplication {
            modules(stubHttp, novelSitesModule)
        }
        try {
            val plugin = koin.koin.getAll<SitePlugin>().single { it.id == SiteId.COPYNOVEL }
            assertNotNull(plugin.feedSource)
            assertNotNull(plugin.searchSource)
            assertNotNull(plugin.novelSource)
            assertNotNull(plugin.linkResolver)
            assertNotNull(plugin.hostRouter)
        } finally {
            koin.close()
        }
    }
}
