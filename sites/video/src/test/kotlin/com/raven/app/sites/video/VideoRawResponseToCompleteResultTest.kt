package com.raven.app.sites.video

import com.raven.app.core.common.RustContract
import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SiteId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Armed native-contract tests for the video site parsers: with `setLegacyForbidden(true)` the
 * Kotlin extractors may not answer, so every successful decode must come from the native core.
 */
class VideoRawResponseToCompleteResultTest {

    private fun armed(block: () -> Unit) {
        assumeTrue(RustParsers.load())
        assertTrue("native contract must be available", RustContract.handshake())
        RustContract.setLegacyForbidden(true)
        try {
            block()
        } finally {
            RustContract.setLegacyForbidden(false)
        }
    }

    @Test
    fun hohojCategoriesAndStreamDecodeThroughNativeParsersWhenArmed() {
        val categoriesHtml = """
            <html><body>
                <a href="/main_ctg?id=12&amp;name=Samples+%2F+Extras">Samples / Extras</a>
                <a href="https://example.test/main_ctg?id=13&amp;name=Off-site">Off-site</a>
            </body></html>
        """.trimIndent()
        val streamUrl = "https://video-7.ggjav.com/samples/master.m3u8?token=fixture"
        val embedHtml = """<video id="my-video" src="$streamUrl"></video>"""

        armed {
            val categories = HohojParser.nativeCategories(categoriesHtml)
            assertNotNull(categories)
            val category = categories!!.single()
            assertEquals("12/Samples / Extras", category.id)
            assertEquals("Samples / Extras", category.title)
            assertEquals("https://hohoj.tv/main_ctg?id=12&name=Samples+%2F+Extras", category.url)

            val stream = HohojParser.nativeStream(
                VideoHtmlPage(embedHtml, "https://hohoj.tv/embed?id=101", fromCache = false),
            )
            assertNotNull(stream)
            assertEquals(streamUrl, stream!!.url)
            assertTrue(stream.isHls)
            assertEquals("application/vnd.apple.mpegurl", stream.mimeTypeHint)
        }
    }

    @Test
    fun iwaraFeedAndCommentsDecodeThroughNativeParsersWhenArmed() {
        val feedJson = """
            {
              "page": 0, "limit": 20, "count": 40,
              "results": [
                {
                  "id": "vidA", "title": "First MMD", "slug": "first-mmd",
                  "numViews": 1200, "numLikes": 85, "thumbnail": 2,
                  "createdAt": "2026-05-01T12:00:00Z",
                  "file": {"id": "f1", "duration": 185},
                  "user": {"id": "u1", "username": "alice", "name": "Alice"},
                  "tags": [{"id": "mmd"}]
                }
              ]
            }
        """.trimIndent()
        val commentsJson = """
            {
              "count": 2,
              "results": [
                {"id": "cm1", "body": "Nice!", "createdAt": "2026-05-01T12:00:00Z",
                 "user": {"name": "Fan", "username": "fan"}},
                {"id": "cm2", "body": "Great work", "createdAt": "2026-05-02T08:30:00Z",
                 "user": {"username": "viewer"}}
              ]
            }
        """.trimIndent()

        armed {
            val page = IwaraFeed.publicPage(
                feedJson,
                FeedRequest(SiteId.IWARA, page = 1),
                gallery = false,
                cached = false,
            )
            assertNotNull(page)
            assertEquals(40, page!!.totalCount)
            assertEquals(2, page.totalPages)
            assertEquals(2, page.nextPage)
            assertTrue(page.hasMore)
            val item = page.items.single()
            assertEquals("vidA", item.id)
            assertEquals("First MMD", item.title)
            assertEquals("https://www.iwara.tv/video/vidA/first-mmd", item.url)
            assertEquals("https://i.iwara.tv/image/thumbnail/f1/thumbnail-02.jpg", item.coverUrl)
            assertEquals(185, item.durationSeconds)
            assertEquals(1200L, item.views)
            assertEquals(85L, item.likes)
            assertEquals("2026-05-01", item.dateLabel)
            assertEquals(listOf("mmd"), item.tags.map { it.slug })

            val discussion = nativeIwaraDiscussion(commentsJson, "video/vidA", offset = 0)
            assertNotNull(discussion)
            val comments = discussion!!.comments
            assertEquals(2, comments.size)
            assertEquals(2, discussion.total)
            assertNull(discussion.nextOffset)
            assertEquals("cm1", comments[0].id)
            assertEquals("Fan", comments[0].author)
            assertEquals("Nice!", comments[0].body)
            assertEquals("2026-05-01", comments[0].timestampLabel)
            assertEquals("cm2", comments[1].id)
            assertEquals("viewer", comments[1].author)
            assertEquals("Great work", comments[1].body)
            assertNotNull(discussion.targets)
            assertEquals("video/vidA", discussion.targets!!.subjectId)
            assertEquals(setOf("cm1", "cm2"), discussion.targets!!.replyCounts.keys)
        }
    }

    @Test
    fun leakGalleryListingAndDetailDecodeThroughNativeParsersWhenArmed() {
        val streamUrl = "https://cdn.leakgallery.com/samples/demo.mp4"
        val listingHtml = """
            <app-medias-album><div id="scroller">
                <a class="media-content" href="/creator/demo-101">
                    <div class="thumbnail-container"><img src="https://cdn.leakgallery.com/samples/cover.jpg"></div>
                    <p class="media-title">Example &amp; Clip</p>
                </a>
            </div></app-medias-album>
            <script id="ng-state" type="application/json">
                {"home":[{"id":101,"is_video":true,"duration":67,"views_count":12,"likes_count":3,
                "caption_title":"Example & Clip","file_path":"samples/demo.mp4",
                "thumbnail_path":"samples/cover.jpg","tags":[{"slug":"sample"}]}]}
            </script>
        """.trimIndent()
        val detailHtml = """
            <link rel="canonical" href="https://leakgallery.com/creator/demo-101">
            <meta property="og:title" content="Example &amp; Clip">
            <video><source src="$streamUrl" type="video/mp4"></video>
            <script id="ng-state" type="application/json">
                {"detail":{"id":101,"is_video":true,"duration":67,"caption_title":"Example & Clip",
                "caption_description":"A sample clip","file_path":"samples/demo.mp4",
                "thumbnail_path":"samples/cover.jpg","tags":[{"slug":"sample"}]}}
            </script>
        """.trimIndent()
        val detailUrl = "https://leakgallery.com/creator/demo-101"

        armed {
            val cards = LeakGalleryParser.nativeFeed(
                VideoHtmlPage(listingHtml, "https://leakgallery.com/", fromCache = false),
            )
            assertNotNull(cards)
            val card = cards!!.single()
            assertEquals("101", card.item.id)
            assertEquals("Example & Clip", card.item.title)
            assertEquals(detailUrl, card.item.url)
            assertEquals(streamUrl, card.file)
            assertEquals(67, card.item.durationSeconds)
            assertEquals(12L, card.item.views)
            assertEquals(3L, card.item.likes)
            assertEquals(listOf("sample"), card.item.tags.map { it.slug })

            val link = LeakGalleryParser.videoLink(detailUrl)
            assertNotNull(link)
            val detail = LeakGalleryParser.nativeDetail(
                VideoHtmlPage(detailHtml, detailUrl, fromCache = false),
                link!!,
            )
            assertNotNull(detail)
            assertEquals("101", detail!!.item.id)
            assertEquals("Example & Clip", detail.item.title)
            assertEquals("A sample clip", detail.description)
            assertEquals(streamUrl, detail.streams.single().url)
            assertEquals("video/mp4", detail.streams.single().mimeTypeHint)
            assertEquals(listOf("sample"), detail.tags.map { it.slug })
            assertFalse(detail.item.title.isBlank())
        }
    }

    @Test
    fun malformedVideoResponsesRefuseKotlinFallbackWhenArmed() {
        // Each malformed input makes the native parser return no frame, so the armed contract
        // throws IllegalStateException instead of falling back to the Kotlin extractor.
        assumeTrue(RustParsers.load())
        assertTrue("native contract must be available", RustContract.handshake())
        RustContract.setLegacyForbidden(true)
        try {
            assertThrows(IllegalStateException::class.java) {
                HohojParser.nativeCategories("""<html><head><base href="https://evil.example/"></head></html>""")
            }
            assertThrows(IllegalStateException::class.java) {
                IwaraFeed.publicPage(
                    "<html>challenge</html>",
                    FeedRequest(SiteId.IWARA, page = 1),
                    gallery = false,
                    cached = false,
                )
            }
            assertThrows(IllegalStateException::class.java) {
                LeakGalleryParser.nativeFeed(
                    VideoHtmlPage("<html>challenge</html>", "https://leakgallery.com/", fromCache = false),
                )
            }
        } finally {
            RustContract.setLegacyForbidden(false)
        }
    }
}
