package com.raven.app.sites.video

import com.raven.app.core.common.RustParsers
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NativePlayerPageTest {
    private val schema = """
        <script type="application/ld+json">
        {"@type":"VideoObject","uploadDate":"2023-01-02","description":"About","duration":"PT10M"}
        </script>
    """

    private fun <T : Any> compare(expected: T, native: T?) {
        if (RustParsers.available) assertEquals(expected, checkNotNull(native)) else assertNull(native)
    }

    @Test
    fun hanimeChecksAllFieldsAndRelatedScope() {
        val base = HanimeSitePlugin.BASE_URL
        val target = "$base/watch?v=12"
        val html = """
            $schema
            <div id="shareBtn-title">Title</div>
            <video id="player" poster="/poster.jpg"><source src="/a.mp4" size="720p"></video>
            <div class="video-details-wrapper">觀看次數：1.2K 92%</div>
            <a id="video-artist-name" href="/brand/one">Studio</a>
            <div class="single-video-tag">
                <a href="?tags%5B%5D=%23+Topic">Tag (12)</a>
                <a href="?tags[]=add">Action</a><a>Foo（1,200）</a>
            </div>
            <a href="/search?genre=3DCG">Category</a>
            <div class="comment-list"><div class="comment"><p>Hello</p><time>Today</time></div></div>
            <div id="related-tabcontent"><div class="video-item-container">
                <a class="video-link" href="/watch?v=55"></a><div class="title">Related</div>
            </div></div>
        """
        val expected = HanimeParser.parseDetail(Jsoup.parse(html, target), target, base)
        assertEquals(2, expected.tags.size)
        assertEquals(1, expected.related.size)
        compare(expected, NativePlayerPage.Hanime.parse(html, target, base))
        assertNull(NativePlayerPage.Hanime.parse("<video></video>", target, base))
    }

    @Test
    fun hanimeParsesDataSrcStreamsConsistentlyWithRust() {
        val base = HanimeSitePlugin.BASE_URL
        val target = "$base/watch?v=410117"
        val html = """
            $schema
            <div id="shareBtn-title">DataSrc Title</div>
            <video id="player" poster="/poster.jpg">
                <source data-src="https://vdownload.hembed.com/410117-720p.mp4" type="video/mp4" size="720">
            </video>
        """
        val expected = HanimeParser.parseDetail(Jsoup.parse(html, target), target, base)
        assertEquals(1, expected.streams.size)
        assertEquals("720p", expected.streams.single().label)
        assertEquals("https://vdownload.hembed.com/410117-720p.mp4", expected.streams.single().url)
        compare(expected, NativePlayerPage.Hanime.parse(html, target, base))
    }

    @Test
    fun r34vKeepsEscapesGroupsCommentsAndDownloads() {
        val base = R34vSitePlugin.BASE_URL
        val target = "$base/video/121/"
        val html = """
            $schema
            <script>var flashvars = { video_url: '/video-1080p.mp4', video_id: '121',
                video_url_text: '1080p', video_title: "An escaped \"title\"", vtt_url:'/page.vtt' };</script>
            <span class="item_info">12:34</span><span class="item_info">25,200 views</span>
            <a href="/720p.mp4?download=true">Download</a>
            <div class="vp-group__title">Tags</div><a href="/tags/example/">Example</a>
            <div class="vp-group__title">Characters</div><p><a href="/characters/example/">Name</a></p>
            <div id="tab_comments"><div class="comment"><a class="author">A</a><div class="text">Text</div></div></div>
            <div class="vp-desc">Two<br>Lines</div>
        """
        val expected = R34vDetailParser.parseDetail(html, target, base)
        assertEquals(1, expected.characters.size)
        assertEquals(1, expected.comments.size)
        compare(expected, NativePlayerPage.R34v.parse(html, target, base))
    }

    @Test
    fun hubResolvesTaxonomyAndMixedDefinitions() {
        val base = PornhubSitePlugin.BASE_URL
        val target = "$base/view_video.php?viewkey=deadbeef121"
        val html = """
            $schema
            <meta property="og:title" content="Title"><meta property="og:image" content="/cover.jpg">
            <script>var data={"video_duration":65,"mediaDefinitions":[
              {"videoUrl":"https://example.invalid/main.mp4","format":"mp4","quality":"720"},
              {"quality":"1080","format":"hls","videoUrl":"https://example.invalid/stream.m3u8"}],
              "vtt":"https://example.invalid/story.vtt"};</script>
            <div class="video-info-row">
               <a href="/model/user"><img data-src="/a.jpg">User</a>
               <a href="/tags/topic">Topic</a><a href="/video?c=31">Category</a>
            </div>
            <div class="commentBlock" id="abcd"><div class="commentMessage">Hello</div></div>
        """
        val doc = Jsoup.parse(html, target)
        val expected = PornhubParser.parseDetail(doc, target, base, PornhubParser.extractStreams(doc))
        assertEquals(2, expected.streams.size)
        assertEquals(1, expected.categories.size)
        compare(expected, NativePlayerPage.Pornhub.parse(html, target, base))
    }

    @Test
    fun cospieValidatesRelatedCardsAndPreservesOpaquePaths() {
        val target = "${CospieParser.BASE_URL}/watch/7"
        val link = requireNotNull(CospieParser.videoLink(target))
        val html = """
            $schema<title>Title</title><video controls src="/s/7.mp4?a=%2F&amp;b=2" poster="/cover.png"></video>
            <div class="grid">
                <a class="card" href="/watch/8"><h3>Second</h3><span class="duration">1:23</span></a>
                <a class="card" href="https://example.invalid/watch/9"><h3>Other</h3></a>
            </div>
        """
        val page = VideoHtmlPage(html, target, false)
        compare(CospieParser.detail(page.document, link), CospieParser.nativeDetail(page, link))
        val feed = VideoHtmlPage("$html<a href='/?page=2'>Next</a>", "${CospieParser.BASE_URL}/", false)
        compare(CospieParser.cards(feed.document) to 2, CospieParser.nativeListing(feed))
    }

    @Test
    fun leakGalleryJoinsRecordsAndChecksStreamIdentity() {
        val target = "${LeakGalleryParser.BASE_URL}/creator/title-12"
        val link = requireNotNull(LeakGalleryParser.videoLink(target))
        val row = """{"id":15,"is_video":true,"title":"Other","duration":13}"""
        val html = """
            <link rel="canonical" href="$target"><video><source type="video/mp4" src="https://cdn.leakgallery.com/p.mp4"></video>
            <script id="ng-state">{"main":{"id":12,"is_video":true,"caption_title":"Title",
               "file_path":"p.mp4","suggested_media":[$row],"tags":[{"slug":"one"}]},"other":[$row]}</script>
            <app-medias-album><div id="scroller"><a class="media-content" href="/creator/other-15"></a></div></app-medias-album>
        """
        val page = VideoHtmlPage(html, target, false)
        compare(LeakGalleryParser.detail(page.document, link), LeakGalleryParser.nativeDetail(page, link))
        compare(LeakGalleryParser.feed(page.document), LeakGalleryParser.nativeFeed(page))
        val rooted = VideoHtmlPage(
            """<base href="/">""" + html.replace(target, "creator/title-12")
                .replace("/creator/other-15", "creator/other-15"),
            target, false,
        )
        val cards = LeakGalleryParser.feed(rooted.document)
        assertEquals("15", cards.single().item.id)
        compare(cards, LeakGalleryParser.nativeFeed(rooted))
        compare(LeakGalleryParser.detail(rooted.document, link), LeakGalleryParser.nativeDetail(rooted, link))
    }

    @Test
    fun iwaraSharesItemMappingAndFiltersGalleryVideoFiles() {
        val data = IwaraPayloadParser.parseJson(
            """{"id":"sample","title":"Sample","body":"Description","files":[
            {"name":"part.MOV"},{"name":"picture.png","id":"page-id","height":55}]}""",
        ) as JsonObject
        val related = JsonArray(listOf(data, data))
        val comments = IwaraPayloadParser.parseJson("""[{},{"body":"Extra","createdAt":"2020-05-03T00:00:00"}]""") as JsonArray
        for (gallery in listOf(true, false)) {
            val detail = IwaraDetailParser.publicDetail(data, related, comments, gallery)
            if (!RustParsers.available) {
                assertNull(detail)
                continue
            }
            val actual = checkNotNull(detail)
            val expected = if (gallery) IwaraPayloadParser.parseImageItem(data) else IwaraPayloadParser.parseVideoItem(data)
            assertEquals(expected, actual.item)
            assertEquals(IwaraPayloadParser.parseComments(comments), actual.comments)
            assertEquals(0, actual.related.size)
            if (gallery) assertEquals(IwaraDetailParser.parseGalleryFiles(data).first, actual.pages)
        }
    }
}
