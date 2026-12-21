package com.raven.app.core.model

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SiteModelsTest {

    @Test
    fun sharedAccountsListCanonicalOwnerFirstAndPreserveIndependentIdentities() {
        val sharedEh = listOf(SiteId.EHENTAI, SiteId.EXHENTAI)
        for (id in sharedEh) {
            assertEquals(SiteId.EHENTAI, id.accountId)
            assertEquals(sharedEh, id.accountStorageOwners())
        }
        val sharedCopy = listOf(SiteId.MANGACOPY, SiteId.COPYNOVEL)
        for (id in sharedCopy) {
            assertEquals(SiteId.MANGACOPY, id.accountId)
            assertEquals(sharedCopy, id.accountStorageOwners())
        }
        val excluded = (sharedEh + sharedCopy).toSet()
        for (id in SiteId.ALL_LIVE - excluded + SiteId.RETIRED_KBJ + SiteId.of("custom")) {
            assertEquals(id, id.accountId)
            assertEquals(listOf(id), id.accountStorageOwners())
        }
    }

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Test
    fun legacySiteSectionSpecConstructorHonorsPluginMasks() {
        val legacy = SiteSectionSpec::class.java.getConstructor(
            String::class.java, String::class.java, String::class.java, String::class.java,
            FeedSort::class.java, MediaKind::class.java, Boolean::class.java, Boolean::class.java,
            String::class.java, Int::class.java, Class.forName("kotlin.jvm.internal.DefaultConstructorMarker"),
        )
        assertTrue(legacy.isSynthetic)
        val defaults = SiteSectionSpec(
            "id", "title", "", "", FeedSort.NEWEST, null, isDirectory = false, requiresAuth = false,
            groupTitle = null, accountList = null, fallbackMediaKind = null,
        )
        assertEquals(defaults, legacy.newInstance("id", "title", null, null, null, MediaKind.VIDEO, true, true, "g", 0x1FC, null))
        val explicit = defaults.copy(
            subtitle = "sub", category = "cat", defaultSort = FeedSort.POPULAR, mediaKind = MediaKind.PHOTO,
            requiresAuth = true, groupTitle = "g",
        )
        assertEquals(
            explicit,
            legacy.newInstance("id", "title", "sub", "cat", FeedSort.POPULAR, MediaKind.PHOTO, false, true, "g", 0, null),
        )
        // Default category, sort and requiresAuth only; keep the other arguments at their original positions.
        val mixed = legacy.newInstance("id", "title", "sub", null, null, MediaKind.PHOTO, true, true, "g", 0x98, null)
        assertEquals(defaults.copy(subtitle = "sub", mediaKind = MediaKind.PHOTO, isDirectory = true, groupTitle = "g"), mixed)
        val current = mixed.copy(accountList = SiteAccountList.LIKES, fallbackMediaKind = MediaKind.COMIC)
        assertEquals(current.copy(fallbackMediaKind = null), json.decodeFromString<SiteSectionSpec>(json.encodeToString(current)))
    }

    @Test
    fun `site catalog has 39 live media sources plus local and retired IDs`() {
        assertEquals(13, SiteId.VIDEO_SITES.size)
        assertEquals(setOf(SiteId.HUAZIDM, SiteId.MXFUNS), SiteId.ANIME_SITES)
        assertTrue(SiteId.VIDEO_SITES.containsAll(SiteId.ANIME_SITES))
        assertFalse(SiteId.COSPIE in SiteId.VIDEO_SITES)
        assertTrue(SiteId.COSPIE.isKnown && SiteId.COSPIE.isRetired && SiteId.COSPIE.isFrozen)
        assertEquals("cospie.xyz", SiteId.RETIRED_HOSTS[SiteId.COSPIE])
        assertEquals(null, SiteManifest.preconnectHostOf(SiteId.COSPIE))
        assertTrue(SiteId.RETIRED_COSERTV in SiteId.RETIRED_HOSTS)
        assertFalse(SiteId.RETIRED_COSERTV in SiteId.VIDEO_SITES)
        assertTrue(SiteId.RETIRED_ASMRPLEASURE in SiteId.RETIRED_HOSTS)
        assertFalse(SiteId.RETIRED_ASMRPLEASURE in SiteId.VIDEO_SITES)
        assertTrue(SiteId.JAVMENU in SiteId.AV_SITES)
        assertTrue(SiteId.JAV_GURU in SiteId.AV_SITES)
        assertTrue(SiteId.XASIAT in SiteId.VIDEO_SITES && SiteId.XASIAT !in SiteId.AV_SITES)
        assertTrue(SiteId.PHOTO_SITES.containsAll(listOf(SiteId.BUONDUA, SiteId.PIXIBB)))
        assertTrue(SiteId.LEAKGALLERY in SiteId.VIDEO_SITES)
        assertEquals(SiteId.HANIME1, SiteId.VIDEO_SITES.first())
        assertEquals(6, SiteId.COMIC_SITES.size)
        assertEquals(6, SiteId.SERIAL_COMIC_SITES.size)
        assertEquals(11, SiteId.PHOTO_SITES.size)
        assertTrue(SiteId.COSWIVES in SiteId.PHOTO_SITES)
        assertTrue(SiteId.COSBLAY in SiteId.PHOTO_SITES)
        assertTrue(SiteId.RETIRED_NUDEBIRD in SiteId.RETIRED_HOSTS)
        assertFalse(SiteId.RETIRED_NUDEBIRD in SiteId.PHOTO_SITES)
        assertFalse(SiteId.RETIRED_COSERSLOVE in SiteId.PHOTO_SITES)
        assertTrue(SiteId.FOAMGIRL in SiteId.PHOTO_SITES)
        assertTrue(SiteId.XXCOSPLAY in SiteId.PHOTO_SITES)
        assertTrue(SiteId.HOHOJ in SiteId.AV_SITES)
        assertEquals(1, SiteId.AUDIO_SITES.size)
        assertEquals(SiteId.ASMR100, SiteId.AUDIO_SITES.first())
        assertEquals(2, SiteId.NOVEL_SITES.size)
        assertEquals(SiteId.LINOVELIB, SiteId.NOVEL_SITES.first())
        assertTrue(SiteId.COPYNOVEL in SiteId.NOVEL_SITES)
        assertTrue(SiteId.RETIRED_SFACG in SiteId.RETIRED_HOSTS)
        assertFalse(SiteId.RETIRED_SFACG in SiteId.NOVEL_SITES)
        assertEquals(39, SiteId.ALL_LIVE.size)
        assertEquals(SiteId.HANIME1, SiteId.ALL_LIVE.first())
        assertEquals(SiteId.COPYNOVEL, SiteId.ALL_LIVE.last())
        assertEquals(39, SiteId.ALL_LIVE.toSet().size)
        assertEquals(40, SiteId.LIBRARY_SOURCES.size)
        assertTrue(SiteId.LOCAL.isLocal)
        assertFalse(SiteId.LOCAL.isLive)
        assertTrue(SiteId.GLOBAL.isGlobal)
        assertFalse(SiteId.GLOBAL.isLive)
        assertFalse(SiteId.GLOBAL in SiteId.ALL_LIVE)
        assertFalse(SiteId.GLOBAL in SiteId.LIBRARY_SOURCES)
        assertTrue(SiteId.GLOBAL.isKnown)
        assertTrue(SiteId.R34V.isLive)
        assertTrue(SiteId.RETIRED_KBJ.isRetired)
        assertTrue(SiteId.RETIRED_KBJFREE.isRetired)
        assertTrue(SiteId.RETIRED_NETFLAV.isRetired)
        assertTrue(SiteId.RETIRED_HDOUJIN.isRetired)
        assertTrue(SiteId.RETIRED_MH160.isRetired)
        assertTrue(SiteId.RETIRED_MYCOMIC.isRetired)
        assertTrue(SiteId.RETIRED_VOMIC.isRetired)
        assertTrue(SiteId.RETIRED_KBJ.isKnown)
        assertTrue(SiteId.RETIRED_KBJFREE.isKnown)
        assertTrue(SiteId.RETIRED_HDOUJIN.isKnown)
        assertTrue(SiteId.RETIRED_MH160.isKnown)
        assertTrue(SiteId.RETIRED_MYCOMIC.isKnown)
        assertTrue(SiteId.RETIRED_VOMIC.isKnown)
        assertFalse(SiteId.RETIRED_HDOUJIN.isLive)
        assertFalse(SiteId.RETIRED_MH160.isLive)
        assertFalse(SiteId.RETIRED_MYCOMIC.isLive)
        assertFalse(SiteId.RETIRED_VOMIC.isLive)
        assertTrue(SiteId.RETIRED_COSERSLOVE.isKnown)
        assertFalse(SiteId.RETIRED_COSERSLOVE.isLive)
        assertTrue(SiteId.RETIRED_COSERSLOVE.isRetired)
        assertTrue(SiteId.RETIRED_COSERSLOVE in SiteId.RETIRED_HOSTS)
        assertEquals(listOf(SiteId.RETIRED_COSERSLOVE, SiteId.COSPIE), SiteId.FROZEN)
        assertTrue(SiteId.RETIRED_COSERSLOVE.isFrozen)
        assertFalse(SiteId.RETIRED_COSERTV.isFrozen)
        assertFalse(SiteId.RETIRED_COSERSLOVE in SiteId.ALL_LIVE)
        assertTrue(SiteId.RETIRED_NUDEBIRD.isKnown)
        assertFalse(SiteId.RETIRED_NUDEBIRD.isLive)
        assertTrue(SiteId.RETIRED_NUDEBIRD.isRetired)
        assertTrue(SiteId.RETIRED_COSERTV.isKnown)
        assertFalse(SiteId.RETIRED_COSERTV.isLive)
        assertTrue(SiteId.RETIRED_COSERTV.isRetired)
        assertFalse(SiteId("unknown").isKnown)
    }

    @Test
    fun `site id serializes transparently as plain json string`() {
        val encoded = json.encodeToString(SiteId.COSPLAYTELE)
        assertEquals("\"cosplaytele\"", encoded)
        assertEquals(SiteId.COSPLAYTELE, json.decodeFromString<SiteId>(encoded))
        assertEquals(SiteId.RETIRED_COSERSLOVE, json.decodeFromString<SiteId>("\"coserslove\""))
        assertEquals(SiteId.RETIRED_COSERTV, json.decodeFromString<SiteId>("\"cosertv\""))
        assertEquals(SiteId.R34V, SiteId.of("  R34V "))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `blank site id is rejected`() {
        SiteId("   ")
    }

    @Test
    fun `site descriptor matches primary mirrors api and media domains accurately`() {
        val iwara = SiteDescriptor(
            id = SiteId.IWARA,
            displayName = "Iwara",
            primaryKind = MediaKind.VIDEO,
            supportedKinds = setOf(MediaKind.VIDEO, MediaKind.PHOTO),
            defaultHost = "www.iwara.tv",
            capabilities = setOf(SiteCapability.FEED, SiteCapability.DUAL_MEDIA, SiteCapability.AUTH),
            networkProfile = SiteNetworkProfile(
                apiBase = "https://apiq.iwara.tv",
                apiHosts = setOf("apiq.iwara.tv", "api.iwara.tv"),
                mediaDomains = setOf("iwara.tv"),
            ),
        )
        assertTrue(iwara.matchesHost("iwara.tv"))
        assertTrue(iwara.matchesHost("www.iwara.tv"))
        assertFalse(iwara.matchesHost("apiq.iwara.tv"))
        assertTrue(iwara.matchesRequestHost("apiq.iwara.tv"))
        assertTrue(iwara.matchesMediaHost("filesq.iwara.tv"))
        assertTrue(iwara.matchesMediaHost("i.iwara.tv"))
        assertFalse(iwara.matchesMediaHost("notiwara.tv"))

        val jm = SiteDescriptor(
            id = SiteId.JMCOMIC,
            displayName = "JMComic",
            primaryKind = MediaKind.COMIC,
            defaultHost = "jmcomic-zzz.one",
            mirrorHosts = listOf("18comic.ink", "jmcomic-zzz.org", "18comic.vip"),
            capabilities = setOf(SiteCapability.FEED, SiteCapability.SEARCH, SiteCapability.MIRRORS),
        )
        assertTrue(jm.matchesHost("18comic.ink"))
        assertTrue(jm.matchesHost("www.18comic.vip"))
        assertFalse(jm.matchesHost("evil-18comic.ink"))
        assertEquals(
            listOf("jmcomic-zzz.one", "18comic.ink", "jmcomic-zzz.org", "18comic.vip"),
            jm.allHosts,
        )
    }
}
