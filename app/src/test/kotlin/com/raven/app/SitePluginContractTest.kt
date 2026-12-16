package com.raven.app

import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.ReaderSection
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.AuthMode
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteSessionStore
import com.raven.app.core.sitespi.directorySections
import com.raven.app.core.sitespi.featuredSections
import com.raven.app.core.sitespi.feedSections
import com.raven.app.sites.audio.audioSitesModule
import com.raven.app.sites.comic.comicSitesModule
import com.raven.app.sites.gallery.gallerySitesModule
import com.raven.app.sites.novel.novelSitesModule
import com.raven.app.sites.video.videoSitesModule
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.koin.dsl.koinApplication
import org.koin.dsl.module

/**
 * Contract test verifying structural, SPI, capability, auth, and host-isolation invariants
 * across all registered [com.raven.app.core.sitespi.SitePlugin] implementations.
 */
class SitePluginContractTest {

    @Test fun builtInReadersRetainSettingsAndPostOnlyWhereSupported() = runTest {
        val plugins = buildRegistry().builtIns
        val readers = plugins.filter { plugin ->
            val kind = plugin.descriptor.primaryKind
            (kind.isGallery || kind.isNovel) && plugin.id !in setOf(SiteId.MANGACOPY, SiteId.COPYNOVEL)
        }
        assertEquals(24, readers.size)
        readers.forEach { plugin ->
            val toolbar = requireNotNull(plugin.workFeatures().layout.menu.toolbar) { plugin.id.value }
            assertTrue(plugin.id.value, ReaderSection.SETTINGS in toolbar)
        }
        val interactions = plugins.mapNotNull { plugin -> plugin.workFeatures().interactions?.let { plugin.id to it } }
        val writable = interactions.filter { it.second.work.isNotEmpty() || it.second.chapter.isNotEmpty() }
        assertEquals(setOf(SiteId.MANGACOPY, SiteId.COPYNOVEL), writable.map { it.first }.toSet())
        val local = interactions.filter { it.second.options.localLikes }.map { it.first }.toSet()
        assertTrue(local.containsAll(listOf(
            SiteId.EHENTAI, SiteId.EXHENTAI, SiteId.NHENTAI, SiteId.JMCOMIC, SiteId.FOURKUP,
            SiteId.IWARA, SiteId.R34V, SiteId.HANIME1, SiteId.PORNHUB,
        )))
    }

    @Test fun cosersloveHasTwoFeedTargetsButOnlyAlbumSearch() {
        val site = requireNotNull(buildRegistry().get(SiteId.COSERSLOVE))
        val descriptor = site.descriptor
        assertEquals(MediaKind.PHOTO, descriptor.primaryKind)
        assertEquals(setOf(MediaKind.PHOTO, MediaKind.VIDEO), descriptor.supportedKinds)
        assertTrue(descriptor.hasCapability(SiteCapability.DUAL_MEDIA))
        val channel = site.featuredSections().single { it.id == "videos" }
        assertEquals("videos", channel.category)
        assertEquals(MediaKind.VIDEO, channel.mediaKind)
        assertFalse(MediaKind.VIDEO in requireNotNull(site.searchSource).supportedMediaKinds)
        assertFalse(descriptor.matchesRequestHost("img.coserslove.com"))
        assertTrue(descriptor.matchesMediaHost("img.coserslove.com"))
    }

    private fun buildRegistry(): SiteRegistry {
        val koinApp = koinApplication {
            modules(
                module {
                    single<HttpClientAdapter> {
                        object : HttpClientAdapter {
                            override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse =
                                SiteHttpResponse(code = 200, finalUrl = request.url, body = ByteArray(0))
                        }
                    }
                    single<SiteSessionStore> { InMemorySiteSessionStore() }
                },
                videoSitesModule,
                comicSitesModule,
                gallerySitesModule,
                audioSitesModule,
                novelSitesModule,
                appModule,
            )
        }
        return try {
            koinApp.koin.get<SiteRegistry>()
        } finally {
            koinApp.close()
        }
    }

    @Test
    fun `all registered site plugins satisfy SPI metadata, capability, auth and host contracts`() {
        val registry = buildRegistry()
        val plugins = registry.allPlugins()
        assertEquals(SiteId.ALL_LIVE.size, plugins.size)
        assertEquals(SiteId.ALL_LIVE, plugins.map { it.id })

        plugins.forEach { plugin ->
            val desc = plugin.descriptor
            assertTrue("displayName blank for ${plugin.id}", desc.displayName.isNotBlank())
            assertTrue("shortName blank for ${plugin.id}", desc.shortName.isNotBlank())
            assertTrue("defaultHost blank for ${plugin.id}", desc.defaultHost.isNotBlank())
            assertTrue("defaultHost not matched for ${plugin.id}", desc.matchesHost(desc.defaultHost))
            assertTrue("hostRouter candidates empty for ${plugin.id}", plugin.hostRouter.candidateHosts().isNotEmpty())

            when (desc.primaryKind) {
                MediaKind.VIDEO -> {
                    // Preview-only video sites (external embeds without direct media URLs) expose
                    // their posts through the gallery reader instead of a native VideoSource.
                    if (!desc.hasCapability(SiteCapability.PREVIEW_ONLY)) {
                        assertNotNull("Missing videoSource for ${plugin.id}", plugin.videoSource)
                    }
                }
                MediaKind.COMIC,
                MediaKind.SERIAL_COMIC,
                MediaKind.PHOTO,
                -> assertNotNull("Missing gallerySource for ${plugin.id}", plugin.gallerySource)
                // 音声站复用 VideoSource 承载音频流解析（流的 URL 即音频文件）。
                MediaKind.AUDIO -> assertNotNull("Missing videoSource for ${plugin.id}", plugin.videoSource)
                MediaKind.NOVEL -> assertNotNull("Missing novelSource for ${plugin.id}", plugin.novelSource)
            }

            val feeds = plugin.feedSections()
            val directories = plugin.directorySections()
            val catalogue = feeds + directories
            val featured = plugin.featuredSections()
            assertTrue("No native content channel on ${plugin.id}", feeds.isNotEmpty())
            assertTrue("Non-directory in directory channels on ${plugin.id}", directories.all { it.isDirectory })
            assertTrue("Blank channel identity or label on ${plugin.id}", catalogue.none { it.id.isBlank() || it.title.isBlank() })
            assertEquals("Duplicate channel on ${plugin.id}", catalogue.size, catalogue.map { it.isDirectory to it.id }.distinct().size)
            assertTrue("Missing or unreachable home channels on ${plugin.id}", featured.isNotEmpty() && catalogue.containsAll(featured))
            assertEquals(desc.featuredSectionIds, featured.take(desc.featuredSectionIds.size).map { it.id })

            if (desc.hasCapability(SiteCapability.FEED)) {
                assertNotNull("FEED capability without feedSource on ${plugin.id}", plugin.feedSource)
            }
            assertEquals("Search declaration differs from its implementation on ${plugin.id}",
                plugin.searchSource != null, desc.hasCapability(SiteCapability.SEARCH))
            if (desc.hasCapability(SiteCapability.DIRECTORY)) {
                assertNotNull("DIRECTORY capability without directorySource on ${plugin.id}", plugin.directorySource)
            }
            if (desc.hasCapability(SiteCapability.DUAL_MEDIA)) {
                assertNotNull("DUAL_MEDIA without videoSource on ${plugin.id}", plugin.videoSource)
                assertNotNull("DUAL_MEDIA without gallerySource on ${plugin.id}", plugin.gallerySource)
            }
            if (desc.hasCapability(SiteCapability.AUTH) || plugin.authProvider.requiresAuthGate) {
                assertTrue(
                    "Auth-capable site ${plugin.id} must declare non-None AuthMode",
                    plugin.authProvider.mode != AuthMode.None,
                )
            }

            plugin.linkResolver?.let { resolver ->
                val foreignUrl = "https://unrelated-domain.invalid/item/123"
                assertFalse("Resolver for ${plugin.id} accepted foreign URL", resolver.canHandle(foreignUrl))
                assertNull("Resolver for ${plugin.id} resolved foreign URL", resolver.resolve(foreignUrl))
            }
        }
    }
}
