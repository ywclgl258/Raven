package com.raven.app.sites.video

import com.raven.app.core.common.RustParsers
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class PublicVideoListingTest {
    @Test
    fun publicListingFramesMatchJsoupIncludingPaginationAndLinkPolicies() {
        val samples = listOf(
            PublicVideoListing.Hanime to """
                <div class="video-item-container">
                    <a class="video-link" href="/watch?v=12"></a><div class="title">A &amp; B</div>
                    <img src="data:placeholder" data-src="/a.jpg">
                    <div class="stats-container"><span class="stat-item">90%</span><span class="stat-item">1.5k</span></div>
                    <time>2025-05-01</time><div class="duration">01:03</div><div class="card-mobile-user">Studio</div>
                </div><ul class="pagination"><a href="?page=3">3</a></ul>
            """,
            PublicVideoListing.Missav to """
                <div class="thumbnail group"><a href="/ab-111"></a><img alt="title" data-src="image.jpg">
                    <span class="absolute">01:16</span><span class="bg-red-800">HD</span></div>
                <div class="thumbnail group"><a href="https://invalid.example/no-1"></a><img alt="skip"></div>
                <a href="?page=3">3</a>
            """,
            PublicVideoListing.Hanime to """
                <div class="home-rows-videos-wrapper">
                    <a href="/watch?v=42"><div class="search-videos">
                        <img src="/cover.jpg"><div class="home-rows-videos-title">Episode 1</div>
                    </div></a>
                    <a href="/advert?v=41"><div class="home-rows-videos-title">Ad</div></a>
                </div><ul class="pagination"><a href="?page=3">3</a></ul>
            """,
            PublicVideoListing.Missav to """
                <div class="missav_media-thumbnail missav_media-group">
                    <a href="https://missav.media/ab-112"><img data-src="/new.jpg" alt="Fallback"></a>
                    <span class="missav_media-absolute missav_media-bg-red-800">HD</span>
                    <span class="missav_media-absolute">01:02:03</span>
                    <div class="missav_media-truncate"><a href="/ab-112">Full title</a></div>
                </div><a href="?page=3">3</a>
            """,
            PublicVideoListing.R34v to """
                <div class="thumbs"><div class="item thumb"><a class="th" href="/video/14/">
                <img alt="example" src="x"></a><span class="futa">HD</span></div></div>
                <button class="page-of">Page 2 of 3</button>
            """,
            PublicVideoListing.Pornhub to """
                <div data-video-vkey="abcdefgh"><a href="?viewkey=abcdefgh">mobile</a>
                <span class="time">02:00</span><div class="views">10k views</div>
                <div class="usernameWrap"><a href="/model/example">Example</a></div></div>
                <li class="page_number"><a href="/">3</a></li>
            """,
        )
        samples.forEach { (provider, html) ->
            val doc = Jsoup.parse(html)
            val (base, expected) = when (provider) {
                PublicVideoListing.Hanime -> HanimeSitePlugin.BASE_URL to HanimeParser.parseCards(doc)
                PublicVideoListing.Missav -> MissavSitePlugin.BASE_URL to MissavParser.parseCards(doc)
                PublicVideoListing.R34v -> R34vSitePlugin.BASE_URL to R34vParser.parseCards(doc)
                PublicVideoListing.Pornhub -> PornhubSitePlugin.BASE_URL to PornhubCardParsers.parseCards(doc)
            }
            assertEquals(1, expected.size)
            if ("missav_media-thumbnail" in html) {
                assertEquals("Full title", expected.single().title)
                assertEquals(3723, expected.single().durationSeconds)
            }
            if (RustParsers.available) {
                val page = provider.parse(html, base)
                assertNotNull(page)
                assertEquals(expected, page?.items)
                assertEquals(3, page?.lastPage)
            }
        }
    }

    @Test
    fun detailPreservesSchemaFallbackRelationsAndRelatedItems() {
        val html = """
            <script type="application/ld+json">{"@type":"VideoObject","duration":"PT2M5S","interactionCount":"1.2K"}</script>
            <h1>Title</h1><time datetime="2025-02-01"></time><meta property="og:image" content="/a.jpg">
            <a href="/actresses/person">name</a><a href="/genres/g">Genre</a><a href="/tags/g">duplicate</a>
            <a href="/makers/m">Maker</a><a href="https://invalid.example/makers/b">skip</a>
            <div class="thumbnail group"><a href="/ab-111"></a><img alt="title" data-src="image.jpg"></div>
        """
        val origin = MissavSitePlugin.BASE_URL
        val expected = MissavDetailParser.parseDetail(Jsoup.parse(html, origin), "$origin/ab-112", origin, emptyList())
        assertEquals(125, expected.item.durationSeconds)
        assertEquals(1, expected.categories.size)
        assertEquals(1, expected.related.size)
        if (RustParsers.available) {
            assertEquals(expected, MissavDetailParser.parseNative(html, "$origin/ab-112", origin, emptyList(), null))
        }
    }
}
