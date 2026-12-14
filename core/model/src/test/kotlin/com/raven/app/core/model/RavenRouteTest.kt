package com.raven.app.core.model

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class RavenRouteTest {
    @Test
    fun sharedFeedRouteKeepsSortingPagingMediaAndTagOrder() {
        val request = FeedRequest(
            siteId = SiteId.IWARA, query = "q", sort = FeedSort.VIEWS, page = 3, mediaKind = MediaKind.PHOTO,
            advancedFilters = AdvancedSearchFilters(includeTags = listOf("a", "b", "a")),
        )
        val route = request.toSiteFeedRoute("result")
        assertEquals(3, route.page)
        assertEquals("VIEWS", route.sort)
        assertEquals("PHOTO", route.mediaKind)
        assertEquals(listOf("a", "b"), route.includeTags)
        assertEquals("result", route.title)
    }

    private val json = Json { encodeDefaults = true }

    @Test
    fun `legacy reader arguments retain media identity and resume defaults`() {
        val reader = json.decodeFromString<RavenRoute.Reader>(
            """{"siteId":"mangacopy","mediaId":"work:chapter","url":"https://example.invalid/chapter"}""",
        )
        assertEquals(SiteId.MANGACOPY.value, reader.siteId)
        assertEquals("work:chapter", reader.mediaId)
        assertEquals("https://example.invalid/chapter", reader.url)
        assertEquals(0, reader.startPage)
        assertFalse(reader.offlineOnly)
        assertNull(reader.queueToken)
        assertNull(reader.parent)
    }

    @Test
    fun `browse identity separates media and named segments without changing legacy storage or resume routes`() {
        val video = json.decodeFromString<MediaItem>(
            """{"siteId":"iwara","id":"a:1","kind":"VIDEO","url":"https://example.invalid/v/a","title":"Old"}""",
        )
        val photo = video.copy(kind = MediaKind.PHOTO)
        val audio = video.copy(kind = MediaKind.AUDIO, siteId = SiteId.ASMR100)
        assertEquals("iwara:a:1", video.compositeKey)
        assertEquals(video.compositeKey, photo.compositeKey)
        assertFalse(json.encodeToString(video).contains("browseKey"))
        assertEquals(MediaDestination.VIDEO, video.destination(openReader = true))
        assertEquals(MediaDestination.GALLERY, photo.destination())
        assertEquals(MediaDestination.READER, photo.destination(openReader = true))
        assertEquals(MediaDestination.AUDIO, audio.destination(openReader = true))
        val clips = listOf("clip-intro", "clip-main").map { video.copy(url = "${video.url}#$it") }
        assertEquals(4, (listOf(video, photo) + clips).distinctBy(MediaItem::browseKey).size)
        for (suffix in listOf("?source=mirror", "#t=42", "#00:42", "#comments", "#comment-2")) {
            assertEquals(video.browseKey, video.copy(url = video.url + suffix).browseKey)
        }
        assertEquals(photo.browseKey, photo.copy(url = "${photo.url}#page-2").browseKey)
    }

    @Test
    fun `saved blocked terms route retains its serialized destination id`() {
        val route = json.decodeFromString<RavenRoute>(
            """{"type":"com.raven.app.core.model.RavenRoute.BlockedTerms","siteId":"nhentai"}""",
        )
        assertEquals(RavenRoute.BlockedTerms(SiteId.NHENTAI.value), route)
    }

    @Test
    fun `raven routes round trip both directly and polymorphically`() {
        val routes: List<RavenRoute> = listOf(
            RavenRoute.Home,
            RavenRoute.Explore,
            RavenRoute.Search(initialQuery = "blonde", crossSite = true),
            RavenRoute.Library,
            RavenRoute.Profile,
            RavenRoute.SiteFeed(siteId = SiteId.R34V.value, section = "latest", query = "3d", scope = "TAG", title = "3D"),
            RavenRoute.SiteDirectory(siteId = SiteId.GALLERYEPIC.value, section = "cosers"),
            RavenRoute.SiteFunctions(siteId = SiteId.EHENTAI.value),
            RavenRoute.GalleryDetail(siteId = SiteId.NHENTAI.value, mediaId = "420000", url = "https://nhentai.net/g/420000/"),
            RavenRoute.Reader(
                siteId = SiteId.EHENTAI.value,
                mediaId = "1234",
                url = "https://e-hentai.org/g/1234/abcd/",
                startPage = 5,
                offlineOnly = true,
                queueToken = "q-1",
            ),
            RavenRoute.Downloads(),
            RavenRoute.Downloads(siteId = SiteId.R34V.value),
            RavenRoute.ShelfDetail(shelfId = Shelf.WATCH_LATER_ID),
            RavenRoute.SmartShelfDetail(smartShelfId = "smart-1"),
            RavenRoute.Favorites(),
            RavenRoute.Favorites(siteId = SiteId.EHENTAI.value),
            RavenRoute.History,
            RavenRoute.ImageFavorites,
            RavenRoute.Subscriptions(siteId = SiteId.R34V.value),
            RavenRoute.GlobalInbox,
            RavenRoute.LocalLibrary,
            RavenRoute.Stats,
            RavenRoute.Settings(),
            RavenRoute.SiteAccount(siteId = SiteId.EXHENTAI.value),
            RavenRoute.BlockedTerms(siteId = SiteId.R34V.value),
            RavenRoute.TagDictionary,
            RavenRoute.BackupRestore(),
            RavenRoute.LanSync,
            RavenRoute.StorageMigration,
            RavenRoute.StorageHealth,
            RavenRoute.DuplicateScanner,
        )

        for (route in routes) {
            val encoded = json.encodeToString<RavenRoute>(route)
            val decoded = json.decodeFromString<RavenRoute>(encoded)
            assertEquals(route, decoded)
        }

        val reader = RavenRoute.Reader(
            siteId = SiteId.JMCOMIC.value,
            mediaId = "500000",
            url = "https://jmcomic-zzz.one/album/500000",
        )
        assertEquals(reader, json.decodeFromString<RavenRoute.Reader>(json.encodeToString(reader)))
    }
}
