package com.raven.app.sites.novel

import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Descriptor contracts for both novel sites: routing tables, capabilities and theme slugs. */
class NovelDescriptorsTest {

    @Test
    fun `copynovel descriptor exposes novel-only capabilities with unique section ids`() {
        val descriptor = CopynovelDescriptor.descriptor

        assertEquals(SiteId.COPYNOVEL, descriptor.id)
        assertEquals(MediaKind.NOVEL, descriptor.primaryKind)
        assertEquals(setOf(MediaKind.NOVEL), descriptor.supportedKinds)
        assertEquals(CopynovelDescriptor.HOST, descriptor.defaultHost)
        assertTrue("www.copymanga.com" in descriptor.mirrorHosts)
        assertEquals(
            setOf(
                SiteCapability.FEED,
                SiteCapability.EXPLORE,
                SiteCapability.SEARCH,
                SiteCapability.DIRECTORY,
                SiteCapability.TAGS,
                SiteCapability.COMMENTS,
                SiteCapability.AUTHORS,
                SiteCapability.AUTH,
                SiteCapability.MIRRORS,
                SiteCapability.LISTING_TAGS,
            ),
            descriptor.capabilities,
        )
        assertEquals(listOf(FeedSort.POPULAR, FeedSort.NEWEST), descriptor.feedSorts)
        assertEquals(CopynovelDescriptor.SECTIONS.size, descriptor.sections.size)
        assertEquals(descriptor.sections.map { it.id }.size, descriptor.sections.map { it.id }.toSet().size)
        assertTrue(descriptor.featuredSectionIds.all { id -> descriptor.sections.any { it.id == id } })
        assertEquals("https://www.mangacopy.com/", descriptor.networkProfile.referer)
        assertEquals(CopynovelDescriptor.API_BASE, descriptor.networkProfile.apiBase)
        assertTrue(descriptor.networkProfile.apiHosts.isNotEmpty())
    }

    @Test
    fun `copynovel theme sections mirror the theme table exactly`() {
        val themeSections = CopynovelDescriptor.SECTIONS.filter { it.id.startsWith("theme_") }

        val shortcuts = CopynovelDescriptor.THEMES.map { it.first }
        assertTrue(shortcuts.containsAll(listOf("qingchun", "chuanyue", "mofa", "zhandou", "yishijie")))
        assertTrue(shortcuts.intersect(setOf("shenghuo", "mengxi", "shengui", "gedou", "dongfang")).isEmpty())
        assertEquals("shenghuo", CopynovelDescriptor.resolveThemeSlug("theme_shenghuo"))
        assertEquals("dongfang", CopynovelDescriptor.resolveThemeSlug("东方"))
        assertEquals(CopynovelDescriptor.THEMES.size, themeSections.size)
        CopynovelDescriptor.THEMES.forEach { (slug, label) ->
            val section = themeSections.single { it.id == "theme_$slug" }
            assertEquals(label, section.title)
            assertEquals("theme_$slug", section.category)
            assertEquals("题材", section.groupTitle)
            assertEquals(MediaKind.NOVEL, section.mediaKind)
        }
    }

    @Test
    fun `resolveThemeSlug accepts slugs labels case variants and theme prefixes but rejects garbage`() {
        assertEquals("qihuan", CopynovelDescriptor.resolveThemeSlug("qihuan"))
        assertEquals("qihuan", CopynovelDescriptor.resolveThemeSlug("theme_qihuan"))
        assertEquals("qihuan", CopynovelDescriptor.resolveThemeSlug("  QIHUAN "))
        assertEquals("qihuan", CopynovelDescriptor.resolveThemeSlug("奇幻"))
        assertEquals("custom-theme_1", CopynovelDescriptor.resolveThemeSlug("custom-theme_1"))
        assertEquals(null, CopynovelDescriptor.resolveThemeSlug("a"))
        assertEquals(null, CopynovelDescriptor.resolveThemeSlug("has space"))
        assertEquals(null, CopynovelDescriptor.resolveThemeSlug("   "))
        assertEquals(null, CopynovelDescriptor.resolveThemeSlug(null))
    }

    @Test
    fun `linovelib descriptor advertises read-only novel browsing with sorted sections`() {
        val descriptor = LinovelibDescriptor.descriptor

        assertEquals(SiteId.LINOVELIB, descriptor.id)
        assertEquals(MediaKind.NOVEL, descriptor.primaryKind)
        assertEquals(LinovelibDescriptor.HOST, descriptor.defaultHost)
        assertFalse(SiteCapability.SEARCH in descriptor.capabilities)
        assertTrue(SiteCapability.TAGS in descriptor.capabilities)
        assertTrue(SiteCapability.AUTHORS in descriptor.capabilities)
        assertEquals(LinovelibDescriptor.SECTIONS.size, descriptor.sections.size)
        assertEquals(descriptor.sections.map { it.id }.size, descriptor.sections.map { it.id }.toSet().size)
        assertEquals(
            listOf("lastupdate", "postdate", "newhot", "weekvisit", "monthvisit", "goodnum",
                "weekvote", "monthvote", "weekflower", "monthflower", "weekegg", "monthegg", "full"),
            descriptor.sections.filterNot { it.groupTitle == "文库" }.map { it.id },
        )
        val imprints = descriptor.sections.filter { it.groupTitle == "文库" }
        assertEquals((1..15).toList() + listOf(17, 18), imprints.map { it.id.removePrefix("wenku_").toInt() })
        assertEquals(listOf("lastupdate", "weekvisit", "monthvisit", "goodnum", "full"), descriptor.featuredSectionIds)
        assertEquals("https://www.linovelib.com/", descriptor.networkProfile.referer)
        assertTrue("linovelib.com" in descriptor.networkProfile.mediaDomains)
        assertTrue("img3.readpai.com" in descriptor.networkProfile.mediaDomains)
        assertEquals(FeedSort.NEWEST, descriptor.sections.first { it.id == "lastupdate" }.defaultSort)
        assertEquals(FeedSort.LIKES, descriptor.sections.first { it.id == "goodnum" }.defaultSort)
    }
}
