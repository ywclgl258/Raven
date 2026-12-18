package com.raven.app.tools.sitecanary

import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.AuthMode
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.ImageUnscrambler
import com.raven.app.core.sitespi.MediaTransportHook
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SitePlugin
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SiteGuideContractTest {
    private val plugins = productionRegistry(object : HttpClientAdapter {
        override suspend fun execute(request: SiteHttpRequest): Nothing = error("Metadata must not fetch pages")
    }).allPlugins()

    @Test
    fun guideListsEachLivePluginInManifestOrderWithItsActualSources() {
        val guide = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { it.resolve("docs/SITE_PLUGIN_GUIDE.md") }.first(File::isFile)
        val rows = guide.readText().substringAfter("## 3. ").substringBefore("## 4. ").lineSequence()
            .filter { it.startsWith("| `") && !it.startsWith("| `SiteId`") }
            .map { it.removePrefix("|").removeSuffix("|").split(" | ").map(String::trim) }.toList()
        assertEquals(SiteId.ALL_LIVE, plugins.map { it.id })
        assertEquals(plugins.map { it.id.value }, rows.map { it.first().trim('`') })
        plugins.zip(rows).forEach { (p, row) ->
            val id = p.id.value
            assertEquals(id, 6, row.size)
            assertTrue("$id implementation", p.javaClass.simpleName in row[1])
            assertTrue("$id host", "`${p.descriptor.defaultHost}`" in row[2])
            assertTrue("$id mode", "`${p.authProvider.mode.javaClass.simpleName}`" in row[3])
            assertEquals("$id sources", sources(p), row[4].split(", ").map { it.trim('`') })
        }
    }

    @Test
    fun allLivePluginsUseStandardBrowserUserAgent() {
        plugins.forEach { plugin ->
            val ua = plugin.descriptor.networkProfile.userAgent
            assertTrue("${plugin.id.value} UA must look like a browser: $ua", ua.startsWith("Mozilla/5.0 "))
        }
    }

    @Test
    fun allMediaAndSearchDeclarationsHaveMatchingProviders() {
        plugins.forEach { p ->
            val d = p.descriptor
            val id = p.id.value
            val kinds = d.supportedKinds
            assertTrue("$id primary", d.primaryKind in kinds)
            assertTrue("$id sections", d.sections.mapNotNull { it.mediaKind }.all { it in kinds })
            assertEquals("$id feeds", p.feedSource != null, d.hasCapability(SiteCapability.FEED))
            assertEquals("$id search", p.searchSource != null, d.hasCapability(SiteCapability.SEARCH))
            assertEquals("$id authentication", p.authProvider.mode != AuthMode.None, d.hasCapability(SiteCapability.AUTH))
            assertEquals("$id playback", kinds.any { it.isVideo || it.isAudio }, p.videoSource != null)
            assertEquals("$id books", MediaKind.NOVEL in kinds, p.novelSource != null)
            assertEquals("$id gallery", kinds.any { !it.isVideo && !it.isAudio && !it.isNovel }, p.gallerySource != null)
            assertEquals("$id directories", p.directorySource != null, d.hasCapability(SiteCapability.DIRECTORY))
            assertEquals("$id series", MediaKind.SERIAL_COMIC in kinds, p.seriesSource != null)
            assertEquals("$id dual", MediaKind.PHOTO in kinds && MediaKind.VIDEO in kinds, d.hasCapability(SiteCapability.DUAL_MEDIA))
            assertEquals("$id access", d.networkProfile.requiresAuthGate, p.authProvider.requiresAuthGate)
            assertEquals("$id age", d.hasCapability(SiteCapability.AGE_CONFIRMATION), p.authProvider.mode == AuthMode.AgeConfirmation)
            assertTrue("$id home", kinds.containsAll(p.feedSource?.supportedHomeKinds.orEmpty()))
            p.searchSource?.let { search ->
                assertEquals("$id scopes", d.searchScopes.toSet(), search.supportedScopes)
                assertEquals("$id filters", d.supportedFilters, search.supportedFilters)
                assertTrue("$id search media", kinds.containsAll(search.supportedMediaKinds))
            }
        }
    }

    private fun sources(p: SitePlugin): List<String> = listOfNotNull(
        p.feedSource?.let { "Feed" },
        p.videoSource?.let { "Video" },
        p.gallerySource?.let { "Gallery" },
        p.novelSource?.let { "Novel" },
        p.searchSource?.let { "Search" },
        p.directorySource?.let { "Directory" },
        p.seriesSource?.let { "Series" },
        p.linkResolver?.let { "Link" },
        "Auth".takeUnless { p.authProvider.mode == AuthMode.None },
        "MediaTransportHook".takeUnless { p.mediaTransportHook === MediaTransportHook.None },
        "ImageUnscrambler".takeUnless { p.imageUnscrambler === ImageUnscrambler.None },
    )
}
