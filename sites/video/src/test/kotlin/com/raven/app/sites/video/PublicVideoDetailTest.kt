package com.raven.app.sites.video

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.VideoStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assume.assumeTrue
import org.junit.Test

class PublicVideoDetailTest {
    @Test
    fun rouDetailIncludesSerializedMetadataAndRelatedWithoutHostDom() {
        val base = RouvideoSitePlugin.BASE_URL
        val html = """
            <script>_TSR.router = {video:@R[1]={id:"1234567890abcdef",name:"Selected",
                duration:126.8,viewCount:75,coverImageUrl:"/poster.jpg",createdAt:"2025-02-03"},
                relatedVideos:@R[2]=[@R[3]={id:"abcdefghijklmnop",nameZh:"Next",duration:10}]}</script>
        """.trimIndent().replace('@', '$')
        val page = VideoHtmlPage(html, "$base/v/1234567890abcdef", false)
        val expected = RouvideoParser.parseDetail(page.document, page.location, base, emptyList(), null)
        assertEquals("Selected", expected.item.title)
        assertEquals("Next", expected.related.single().title)
        val native = RouvideoParser.nativeFields(page)
        if (!RustParsers.available) {
            assertNull(native)
            return
        }
        val actual = RouvideoParser.parseDetail(
            { error("Native detail requested a second DOM") }, page.location, base,
            emptyList(), null, null, checkNotNull(native),
        )
        assertEquals(expected, actual)
    }

    private val schema = """
        <script type="application/ld+json">
        {"@type":"VideoObject","duration":"PT1M3S","name":"Schema","description":"Body",
         "thumbnailUrl":["/thumb.jpg"],"interactionCount":"501","uploadDate":"2025-02-04"}
        </script>
    """

    @Test
    fun hohojCompleteResultMatchesJsoupIncludingTagAndCoverSelection() {
        val page = VideoHtmlPage(
            """
                $schema
                <meta property="og:title" content="A &amp; B">
                <meta property="og:image" content="https://invalid.example/bad.jpg">
                <meta property="video:tag" content="Cat"><meta property="video:tag" content=" Cat ">
                <div class="video-item"><a href="/video?id=2">
                    <span class="video-item-title">Related</span><img src="/poster.jpg">
                    <span class="duration">1:02</span>
                </a></div>
            """,
            HohojParser.videoUrl("1"), false,
        )
        val stream = VideoStream("720", "720p", "https://video-7.ggjav.com/index.m3u8", isHls = true)
        val expected = HohojParser.parseDetail(page.document, "1", stream)
        assertEquals("A & B", expected.item.title)
        assertEquals(1, expected.tags.size)
        assertEquals(1, expected.related.size)
        assertEquals(63, expected.item.durationSeconds)
        val native = HohojParser.nativeDetail(page, "1", stream)
        if (RustParsers.available) assertEquals(expected, checkNotNull(native)) else assertNull(native)
    }

    @Test
    fun javMenuKeepsPlayerValidationAndMetadataOnlyRules() {
        val link = checkNotNull(JavMenuParser.videoLink("https://javmenu.com/AB-123"))
        val player = """<div id="primary-player"><video id="seo-main-video" data-m3u8="/index.m3u8"></video></div>"""
        for (media in listOf("", player)) {
            val page = VideoHtmlPage(
                """
                    $schema<link rel="canonical" href="/AB-123"><meta property="og:url" content="/AB-123">
                    <meta property="og:description" content="Synopsis">
                    <h1 class="display-5">AB-123 Name</h1>$media
                    <span class="code"><a href="/code/AB">Series</a></span>
                    <section class="video-list-item"><div class="card">
                        <a href="/XY-222"><span class="card-title">Related</span></a>
                    </div></section>
                """,
                link.canonicalUrl, false,
            )
            val expected = JavMenuParser.detail(page.location, link, JavMenuParser.legacyFields(page.document))
            assertEquals(1, expected.related.size)
            val fields = JavMenuParser.nativeFields(page)
            if (RustParsers.available) {
                assertEquals(expected, JavMenuParser.detail(page.location, link, checkNotNull(fields)))
                assertEquals(listOf("/code/AB" to "Series"), fields.menu?.codes)
            } else {
                assertNull(fields)
            }
        }
    }

    @Test
    fun publicDirectoriesUseTheSameHostAndDuplicateRules() {
        val actors = VideoHtmlPage(
            """
                <div class="page-content">
                    <div class="card"><a href="/actor/AB"><h4>A &amp; B</h4><img src="/x.jpg"></a></div>
                    <div class="card"><a href="/actor/AB"><h4>Duplicate</h4></a></div>
                    <div class="card"><a href="https://invalid.example/actor/CD"><h4>Foreign</h4></a></div>
                </div>
            """,
            "https://javmenu.com/rank/censored/actress", false,
        )
        val categories = VideoHtmlPage(
            """
                <a href="/main_ctg?id=1&amp;name=First">One</a>
                <a href="/main_ctg?id=1&amp;name=Duplicate">Two</a>
                <a href="https://invalid.example/main_ctg?id=2&amp;name=Other">Three</a>
            """,
            HohojParser.videoUrl("1"), false,
        )
        val expectedActors = JavMenuParser.directory(actors.document, "/actor/")
        val expectedCategories = HohojParser.parseCategories(categories.document)
        assertEquals("A & B", expectedActors.single().title)
        assertEquals("First", expectedCategories.single().title)
        val nativeActors = JavMenuParser.nativeDirectory(actors, "/actor/")
        val nativeCategories = HohojParser.nativeCategories(categories.html)
        if (RustParsers.available) {
            assertEquals(expectedActors, checkNotNull(nativeActors))
            assertEquals(expectedCategories, checkNotNull(nativeCategories))
        } else {
            assertNull(nativeActors)
            assertNull(nativeCategories)
        }
    }

    @Test
    fun hohojEmbedKeepsOnlyAnAllowedDirectSourceOrBoundScript() {
        val url = "https://video-7.ggjav.com/one.m3u8"
        for (source in listOf(
            """<video id="my-video"><source src="https://invalid.example/no.m3u8"><source src="$url"></video>""",
            """
                <video id="my-video"></video>
                <script>var video = document.getElementById('my-video');
                var videoSrc = '$url'; hls.loadSource(videoSrc); hls.attachMedia(video);</script>
            """,
        )) {
            val page = VideoHtmlPage(source, HohojParser.videoUrl("1"), false)
            val expected = checkNotNull(HohojParser.parseStream(page.document))
            assertEquals(url, expected.url)
            val native = HohojParser.nativeStream(page)
            if (RustParsers.available) assertEquals(expected, checkNotNull(native)) else assertNull(native)
        }
    }

    @Test
    fun rouVideoDetailPreservesCategoriesAndExcludesOtherVideoStatistics() {
        val base = RouvideoSitePlugin.BASE_URL
        val page = VideoHtmlPage(
            """
                $schema<h1>Selected</h1><meta property="og:image" content="/poster.jpg">
                <a href="/v/abcdefghijklmnop"><h3>Related</h3><span>3:01</span></a>
                <span>2:04</span><span>123次觀看</span>
                <a href="/s/ABCDEFGHIJKLMNOP">Story</a><a href="/v?tag=one">Category</a>
            """,
            "$base/v/1234567890abcdef", false,
        )
        val expected = RouvideoParser.parseDetail(page.document, page.location, base, emptyList(), null)
        assertEquals(124, expected.item.durationSeconds)
        assertEquals(1, expected.related.size)
        assertEquals(1, expected.tags.size)
        assertEquals(1, expected.categories.size)
        val fields = RouvideoParser.nativeFields(page)
        if (RustParsers.available) {
            val actual = RouvideoParser.parseDetail(page.document, page.location, base, emptyList(), null, null, checkNotNull(fields))
            assertEquals(expected, actual)
        } else {
            assertNull(fields)
        }
    }

    @Test
    fun nativeArchiveDetailsSkipTheWorkArticleAndPreserveRelatedItems() {
        assumeTrue(RustParsers.available)
        for (parser in listOf(VideoBrowse.JavGuru, VideoBrowse.Xasiat)) {
            val page = VideoHtmlPage(
                """
                    $schema
                    <article class="video-item"><h1>Selected</h1><a href="/self">Self</a></article>
                    <article class="video-item"><h2>Related</h2><a href="/other">Other</a></article>
                """,
                "https://example.org/selected", false,
            )
            val titles = mutableListOf<String>()
            val fields = checkNotNull(parser.detail(page) { titles.add(it.title); null })
            assertEquals(listOf("Related"), titles)
            assertEquals("Selected", fields.title)
            assertEquals(VideoJsonLdSupport.extractJsonLdVideoMetadata(page.document), fields.schema)
        }
    }

    @Test
    fun nativeAnimeDetailsRequireValidPublicDataAndPreserveEpisodeNumbers() {
        assumeTrue(RustParsers.available)
        val fields = RustParsers.parseText(185, """
            <h1>Show</h1><p class="desc">简介：Intro</p>
            <a href="#playlist1">A<span>Count</span></a><a href="/play/1">One</a>
        """) {
            val values = listOf(text(), text(), text())
            assertEquals(1, int())
            val line = listOf(text(), text())
            assertEquals(1, int())
            values + line + listOf(text(), text())
        }
        assertEquals(listOf("Show", "", "Intro", "1", "A", "/play/1", "One"), fields)
        val response = """{"data":{"vodId":3,"vodName":"Show","playSources":[{"sourceCode":"line","episodes":[null,{}]}]}}"""
        val list = RustParsers.parseText(186, response) {
            assertEquals(3, int())
            assertEquals("Show", text())
            text()
            text()
            int()
            text()
            episodes("3")
        }
        assertEquals(listOf(Episode(AnimeLink("3", "line", 2), "line", "第2集")), list)
        assertNull(RustParsers.parseText(186, response.replaceFirst("{", "{\"code\":4001,")) { true })
    }
}
