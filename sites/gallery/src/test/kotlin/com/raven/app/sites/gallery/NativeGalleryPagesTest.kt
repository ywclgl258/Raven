package com.raven.app.sites.gallery

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.ResolvedLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NativeGalleryPagesTest {
    @Test
    fun wordpressNestedTitlesAndDecoratedPagerMatchTheFullPage() {
        val page = GalleryHttpPage(
            """
            <main><article class="post tag-label">
              <h2 class="entry-title"><a href="/sample-set-one/">Main<br><strong>Album</strong> (12P)</a></h2>
              <time class="entry-date"><span>2025</span><br>12</time>
              <img data-srcset="https://4kup.net/a.jpg 1x, https://4kup.net/b.jpg 2x">
              <a href="/tag/leaf/"><svg><path d="M0 0"></path></svg><span>Leaf</span></a>
            </article><a class="page-numbers" href="/page/3/"><svg><path d="M0 0"></path></svg>3</a></main>
            """.trimIndent(),
            "https://4kup.net/",
            false,
        )
        val parser = WordPressPhotoEngine(buildFourKupConfig(), FakeHttpClientAdapter()).cardParser
        val request = FeedRequest(SiteId.FOURKUP, section = "latest")
        val expected = parser.parseFeedDocument(page.document(), request)
        assertEquals("Main Album (12P)", expected.items.single().title)
        assertEquals("2025 12", expected.items.single().dateLabel)
        assertEquals(12, expected.items.single().pageCount)
        assertEquals(expected.takeIf { RustParsers.available }, parser.rustFeed(page, request))
    }

    @Test
    fun pixibbNestedCardsKeepTrustedPublishersAndTheNumberedLinks() {
        val page = GalleryHttpPage(
            """
            <article><h2 class="post-title"><a href="https://cosplay.pixibb.com/sample/">
              <svg><path d="M0 0"></path></svg><span>Album</span><br>One
            </a></h2><div class="post-thumb"><img src="https://cosplay.pixibb.com/cover.jpg"></div></article>
            <article><h2 class="post-title"><a href="https://invalid.example/sample/">Other</a></h2></article>
            <a href="/home/page/2/">Next</a>
            """.trimIndent(),
            "https://hub.pixibb.com/home/",
            false,
        )
        val doc = page.document()
        val expected = PixiBBRoutes.items(doc)
        assertEquals("Album One", expected.single().title)
        val parsed = PixiBBRoutes.rustAlbumDocument(page, detail = false)
        assertEquals(expected.takeIf { RustParsers.available }, parsed?.cards)
        assertEquals(doc.select("a[href]").eachAttr("abs:href").takeIf { RustParsers.available }, parsed?.links)
    }

    @Test
    fun xxAlbumDescriptionButtonAndNestedRecommendationsMatchTheDom() {
        val page = XxArchivePage(
            """
            <main><article>
              <header><h1><span>Album</span></h1><a href="/tags/leaf"><span>Leaf</span></a></header>
              <div data-controller="lightbox">
                <a data-src="https://media.xxcosplay.com/one.webp"><img width="200" height="300"></a>
                <a data-src="https://invalid.example/two.webp"></a>
                <video><source src="https://media.xxcosplay.com/clip.mp4"></video>
              </div>
              <footer><div data-controller="truncate">
                <span>First<br>Second</span> <button><span>More</span></button>
              </div></footer>
              <section><a class="break-inside-avoid" href="/albums/related"><h3>Part <b>2</b></h3></a></section>
            </article></main>
            """.trimIndent(),
            "https://xxcosplay.com/albums/sample",
            false,
        )
        val work = XxCosplayRoutes.resolve(page.location) as ResolvedLink.Gallery
        val doc = page.document()
        val expected = XxCosplayParser.detail(doc, work)
        assertEquals("First Second More", expected.description)
        assertEquals(1, expected.pages.size)
        assertEquals("Part 2", expected.related.single().title)
        val native = XxCosplayParser.rustAlbum(page, work)
        assertEquals(expected.takeIf { RustParsers.available }, native?.detail)
        assertEquals(XxCosplayParser.videoClips(doc).takeIf { RustParsers.available }, native?.clips)
    }

    @Test
    fun nativeArchiveLinksPreserveQueryPriorityMappedSectionsAndScope() {
        listOf(
            buildEveriaConfig() to listOf("/japan-gallery/page/2/?paged=4", "/tag/sample/page/4/", "/?s=Name%20A&cat=3"),
            buildFourKhdConfig() to listOf("/pages/popular?query-3-page=4", "/search/name/page/2?paged=5"),
            buildFourKupConfig() to listOf("/category/featured/page/3/", "/?s=Art"),
            buildCosplayteleConfig() to listOf("/page/7/", "/category/portrait/"),
            buildCosblayConfig() to listOf("/page/2/", "/?paged=8"),
            buildGalleryEpicConfig() to listOf(
                "/en/parody/24", "/en/characters/42", "/en/cosers/2?coserName=A%2BB",
                "/en/coser/34/5", "/en/character/45", "/en/cosplays/2",
            ),
        ).forEach { (config, paths) ->
            val routes = WordPressPhotoRoutes(config)
            paths.forEach { suffix ->
                val url = config.descriptor.baseUrl + suffix
                val uri = requireNotNull(GalleryUrlUtils.parseUri(url))
                val segments = GalleryUrlUtils.pathSegments(uri)
                val params = GalleryUrlUtils.queryParameters(uri)
                val expected = when (val scheme = config.routeScheme) {
                    is PhotoRouteScheme.WordPressPath -> routes.resolveWordPressPathLink(scheme, segments, params)
                    is PhotoRouteScheme.QueryParamWithPathSearch -> routes.resolveQueryParamPathLink(scheme, segments, params)
                    is PhotoRouteScheme.GalleryEpicRoutes -> routes.resolveGalleryEpicLink(uri.rawPath, params, url)
                }
                val native = routes.nativeArchiveLink(uri.rawPath, segments, params, url)
                assertEquals(url, expected.takeIf { RustParsers.available }, native)
            }
        }
    }

    @Test
    fun epicDirectoryPreservesCountsDeduplicationAndFilteredPager() {
        val descriptor = GALLERY_EPIC_DESCRIPTOR
        val root = descriptor.baseUrl
        val source = GalleryHttpPage(
            """
            <a href="/en/coser/23/1"><h3>Name • 34 Sets</h3><img src="/pictures/cover.jpg"></a>
            <a href="/en/coser/23/1"><h3>Repeated</h3></a>
            <a href="/en/coser/invalid"><h3>Invalid</h3></a>
            <a href="/en/cosers/2?coserName=A%2BB">2</a>
            <a href="/en/cosers/45">45</a>
            """.trimIndent(),
            "$root/en/cosers/1?coserName=A%2BB",
            false,
        )
        val doc = source.document()
        val expected = EpicDirectory(parseDirectoryDocument(doc, descriptor), extractDirectoryTotalPages(doc))
        assertEquals(34, expected.entries.single().itemCount)
        assertEquals(2, expected.totalPages)
        assertEquals(expected.takeIf { RustParsers.available }, source.rustDirectory(descriptor))
        assertEquals("$root/en/cosers/5?coserName=x%2By%3Az", buildDirectoryUrl(root, "cosers:4:x+y:z", 2, null))
        assertEquals("$root/en/characters/2147483653", buildDirectoryUrl(root, "characters:7", Int.MAX_VALUE, null))
        assertNull(buildDirectoryUrl(root, "series:01", 1, null))
    }

    @Test
    fun pixibbDirectoryAndPlayerPreserveEpisodePositionsAndOwnership() {
        val models = GalleryHttpPage(
            """
            <div class="featured__post-single"><h2 class="post-title"><a href="/model/studio/">Studio</a></h2></div>
            <div class="featured__post-single"><h2 class="post-title"><a href="/tag/album/">Album</a></h2></div>
            """.trimIndent(),
            "https://hub.pixibb.com/models/",
            false,
        )
        val expectedModels = PixiBBRoutes.models(models.document())
        assertEquals("studio", expectedModels.single().id)
        assertEquals(expectedModels.takeIf { RustParsers.available }, PixiBBRoutes.nativeModels(models))
        val source = GalleryHttpPage(
            """
            <h1 class="pixibb-videos-heading">Title</h1>
            <div class="pixibb-video-card" data-embed="https://invalid.example/e/abc"></div>
            <div class="pixibb-video-card" data-embed="https://myvidplay.com/e/abc"></div>
            <iframe id="pixibb-player-iframe" src="https://myvidplay.com/e/abc"></iframe>
            <div class="post-information"><a href="https://hub.pixibb.com/model/studio/">Studio</a></div>
            <article><div class="post-title"><a href="/sample/">Album</a></div></article>
            """.trimIndent(),
            "https://cosplay.pixibb.com/sample/videos/",
            false,
        )
        val work = PixiBBRoutes.resolve(source.location) as ResolvedLink.Video
        val expected = PixiBBRoutes.videoDetail(source.document(), work)
        assertEquals(expected.takeIf { RustParsers.available }, PixiBBRoutes.nativeVideo(source, work))
    }

    @Test
    fun explicitEmptyWordPressSearchPreservesCacheAndPagination() {
        val page = GalleryHttpPage(
            """<main><h1>Nothing <b>Found</b></h1><a class="page-numbers" href="/page/2/?s=missing">2</a></main>""",
            "https://everia.club/?s=missing",
            true,
        )
        val parser = WordPressPhotoEngine(buildEveriaConfig(), FakeHttpClientAdapter()).cardParser
        val request = FeedRequest(SiteId.EVERIA, query = "missing")
        val expected = parser.parseFeedDocument(page.document(), request, fromCache = true)
        assertEquals(emptyList<Any>(), expected.items)
        assertEquals(expected.takeIf { RustParsers.available }, parser.rustFeed(page, request))
    }

    @Test
    fun explicitEmptyPixibbArchivePreservesNumberedLinks() {
        val page = GalleryHttpPage(
            """<div class="featured__post magezix-main-blog-wrap"></div><a href="/home/page/2/">Next</a>""",
            "https://hub.pixibb.com/home/",
            false,
        )
        val doc = page.document()
        assertEquals(true, PixiBBRoutes.isEmptySearch(doc))
        val native = PixiBBRoutes.rustAlbumDocument(page, detail = false)
        assertEquals(PixiBBRoutes.items(doc).takeIf { RustParsers.available }, native?.cards)
        assertEquals(doc.select("a[href]").eachAttr("abs:href").takeIf { RustParsers.available }, native?.links)
    }

    @Test
    fun foamEmptySearchSkipsRecommendedAlbums() {
        val source = GalleryHttpPage(
            """
            <div class="filter-tag"><div class="fl_list"><span>A total of 0 articles</span></div></div>
            <article><a href="/123.html">Recommended album</a></article>
            """.trimIndent(),
            "https://foamgirl.net/?post_type=post&s=test",
            true,
        )
        val engine = WordPressPhotoEngine(buildFoamGirlConfig(), FakeHttpClientAdapter())
        val native = engine.cardParser.rustFeed(source, FeedRequest(SiteId.FOAMGIRL, query = "test"))
        val expected = FeedPage(emptyList(), title = "test", fromCache = true)
        assertEquals(expected.takeIf { RustParsers.available }, native)
    }
}
