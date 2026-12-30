package com.raven.app.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards the single-source-of-truth contract: [SiteId] category lists must be exactly what
 * [SiteManifest] declares, so adding a site in one place can never leave the other stale.
 */
class SiteManifestTest {

    @Test
    fun categoryListsAreDerivedFromTheManifest() {
        assertEquals(SiteManifest.ids(SiteGroup.VIDEO), SiteId.VIDEO_SITES)
        assertEquals(SiteManifest.ids(SiteGroup.COMIC), SiteId.COMIC_SITES)
        assertEquals(SiteManifest.ids(SiteGroup.SERIAL_COMIC), SiteId.SERIAL_COMIC_SITES)
        assertEquals(SiteManifest.ids(SiteGroup.PHOTO), SiteId.PHOTO_SITES)
        assertEquals(SiteManifest.ids(SiteGroup.AUDIO), SiteId.AUDIO_SITES)
        assertEquals(SiteManifest.ids(SiteGroup.NOVEL), SiteId.NOVEL_SITES)
        val byGroup = SiteGroup.entries.flatMap { group -> SiteManifest.ids(group) }
        assertEquals(SiteManifest.entries.map { it.id }, byGroup)
        assertEquals(byGroup, SiteId.ALL_LIVE)
        assertEquals(byGroup + SiteId.LOCAL, SiteId.LIBRARY_SOURCES)
    }

    @Test
    fun everyLiveSiteIsRegisteredExactlyOnce() {
        val ids = SiteManifest.entries.map { it.id }
        assertEquals(ids.size, ids.distinct().size)
        assertEquals(ids.toSet(), SiteId.ALL_LIVE.toSet())
        assertTrue(SiteManifest.entries.all { it.id.isLive })
        assertTrue(SiteManifest.entries.none { it.id.isRetired })
        assertTrue(SiteId.FROZEN.none { it.isLive })
        assertTrue(!SiteId.LOCAL.isLive)
    }

    @Test
    fun everySiteDeclaresAHostWithoutDuplicates() {
        for (entry in SiteManifest.entries) {
            val hosts = entry.hosts
            assertTrue("${entry.id} has no host", hosts.isNotEmpty())
            assertEquals("${entry.id} repeats a host", hosts.size, hosts.distinct().size)
            assertTrue("${entry.id} host is not a bare domain", hosts.all { !it.contains('/') && !it.contains(':') })
        }
    }

    @Test
    fun retiredSitesNeverReuseALiveIdentifier() {
        assertTrue(SiteId.RETIRED_HOSTS.keys.none { key -> key in SiteId.ALL_LIVE })
        assertEquals("asmrpleasure.com", SiteId.RETIRED_HOSTS.getValue(SiteId.RETIRED_ASMRPLEASURE))
        assertEquals("jable.vip", SiteId.RETIRED_HOSTS.getValue(SiteId.RETIRED_JABLE))
        assertEquals("sfacg.com", SiteId.RETIRED_HOSTS.getValue(SiteId.RETIRED_SFACG))
    }
}
