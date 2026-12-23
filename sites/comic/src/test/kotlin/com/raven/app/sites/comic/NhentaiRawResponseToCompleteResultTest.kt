package com.raven.app.sites.comic

import com.raven.app.core.common.RustContract
import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * `raw_response_to_complete_result` for nhentai.
 *
 * Each case feeds an unmodified upstream JSON response into the armed native path
 * (`setLegacyForbidden(true)`): any operation the native core cannot answer throws instead of
 * silently falling back to the Kotlin extractor. The same inputs and assertions describe the
 * Kotlin contract that the native frame must reproduce.
 */
class NhentaiRawResponseToCompleteResultTest {

    private val cdnJson = """
        {
          "image_servers": ["https://i1.nhentai.net/", "https://i2.nhentai.net/"],
          "thumb_servers": ["https://t1.nhentai.net/"]
        }
    """.trimIndent()

    private val detailJson = """
        {
          "id": 550001,
          "media_id": "990001",
          "title": { "english": "[ArtistA] Sample Book", "japanese": "[作家A] サンプル本" },
          "thumbnail": { "path": "galleries/990001/cover.jpg.jpg", "width": 350, "height": 495 },
          "num_pages": 3,
          "num_favorites": 888,
          "tags": [
            { "type": "artist", "name": "artist_a", "count": 42 },
            { "type": "character", "name": "heroine", "count": 100 },
            { "type": "category", "name": "doujinshi", "count": 5000 },
            { "type": "language", "name": "chinese", "count": 2000 },
            { "type": "tag", "name": "full color", "count": 900 }
          ],
          "pages": [
            { "number": 1, "path": "galleries/990001/1.webp.webp", "width": 1280, "height": 1800 },
            { "number": 2, "path": "galleries/990001/2.png", "width": 1280, "height": 1800 },
            { "number": 3, "path": "galleries/990001/3.jpg", "width": 1280, "height": 1800 }
          ]
        }
    """.trimIndent()

    private suspend fun armed(block: suspend () -> Unit) {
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
    fun feedListingRawJsonProducesCompleteFeedPage() = runTest {
        val http = FakeHttpClientAdapter()
        http.onUrlText("https://nhentai.net/api/v2/cdn", cdnJson)
        http.onUrlText(
            "https://nhentai.net/api/v2/galleries?page=1",
            """
                {
                  "num_pages": 2,
                  "result": [{
                    "id": 990123,
                    "media_id": "550123",
                    "title": { "english": "Raw Listing", "japanese": "生データ" },
                    "thumbnail": { "path": "galleries/550123/cover.webp.webp", "width": 320, "height": 460 },
                    "num_pages": 12,
                    "num_favorites": 321,
                    "upload_date": 1764547200
                  }]
                }
            """.trimIndent(),
        )
        val plugin = NhentaiSitePlugin(http)

        armed {
            val page = plugin.feedSource.loadFeed(FeedRequest(SiteId.NHENTAI, page = 1))
            assertEquals(1, page.items.size)
            val item = page.items.single()
            assertEquals("990123", item.id)
            assertEquals("Raw Listing", item.title)
            assertEquals("https://nhentai.net/g/990123/", item.url)
            assertEquals("https://t1.nhentai.net/galleries/550123/cover.webp", item.coverUrl)
            assertEquals(12, item.pageCount)
            assertEquals(321L, item.likes)
            assertEquals("2025-12-01", item.dateLabel)
            assertEquals("生データ", item.extra["japaneseTitle"])
            assertEquals(2, page.totalPages)
            assertEquals(2, page.nextPage)
            assertEquals(true, page.hasMore)
            assertFalse(page.fromCache)
        }
    }

    @Test
    fun popularArrayRawJsonDecodesThroughTheNativeListing() = runTest {
        val http = FakeHttpClientAdapter()
        http.onUrlText("https://nhentai.net/api/v2/cdn", cdnJson)
        http.onUrlText(
            "https://nhentai.net/api/v2/galleries/popular",
            """[{"id":7001,"media_id":"9001","title":{"english":"Popular Raw"},"thumbnail":"galleries/9001/t.jpg","num_pages":4}]""",
        )
        val plugin = NhentaiSitePlugin(http)

        armed {
            val page = plugin.feedSource.loadFeed(FeedRequest(SiteId.NHENTAI, section = "popular"))
            assertEquals(listOf("7001"), page.items.map { it.id })
            assertEquals("Popular Raw", page.items.single().title)
            assertEquals("https://t1.nhentai.net/galleries/9001/t.jpg", page.items.single().coverUrl)
            assertEquals(1, page.totalPages)
            assertFalse(page.hasMore)
        }
    }

    @Test
    fun galleryDetailRawJsonProducesCompleteDetail() = runTest {
        val http = FakeHttpClientAdapter()
        http.onUrlText("https://nhentai.net/api/v2/cdn", cdnJson)
        http.onUrlText("https://nhentai.net/api/v2/galleries/550001", detailJson)
        http.onUrlText("https://nhentai.net/api/v2/galleries/550001/related", "[]")
        val plugin = NhentaiSitePlugin(http)

        armed {
            val detail = plugin.gallerySource.loadGalleryDetail("https://nhentai.net/g/550001/")
            assertEquals("550001", detail.item.id)
            assertEquals("[ArtistA] Sample Book", detail.item.title)
            assertEquals("https://t1.nhentai.net/galleries/990001/cover.jpg", detail.item.coverUrl)
            assertEquals(888L, detail.item.likes)
            assertEquals(3, detail.pageCount)
            assertEquals(listOf(1, 2, 3), detail.pages.map { it.index })
            assertEquals(
                listOf(
                    "https://i1.nhentai.net/galleries/990001/1.webp",
                    "https://i2.nhentai.net/galleries/990001/2.png",
                    "https://i1.nhentai.net/galleries/990001/3.jpg",
                ),
                detail.pages.map { it.imageUrl },
            )
            assertEquals("chinese", detail.item.language)
            assertEquals(listOf("artist_a"), detail.authors.map { it.name })
            assertEquals(listOf("heroine"), detail.characters.map { it.label })
            assertEquals(listOf("doujinshi"), detail.categories.map { it.label })
        }
    }

    @Test
    fun commentPageRawJsonProducesCompleteDiscussionPage() = runTest {
        val plugin = NhentaiSitePlugin(FakeHttpClientAdapter())
        val body = """
            {
              "num_pages": 2,
              "total": 3,
              "result": [
                { "gallery_id": 7, "id": 11, "body": "First comment", "poster": { "username": "Alice" }, "post_date": 1764547200 },
                { "gallery_id": 7, "id": 11, "body": "Duplicate id", "poster": { "username": "Bob" } },
                { "gallery_id": 8, "id": 12, "body": "Other gallery", "poster": { "username": "Eve" } },
                { "gallery_id": 7, "id": 13, "body": "   ", "poster": { "username": "Nobody" } },
                { "gallery_id": 7, "id": 14, "body": "Second", "poster": {} }
              ]
            }
        """.trimIndent()

        armed {
            val page = plugin.decodeCommentPage(body, gallery = 7, page = 1)
            assertEquals(listOf("11", "14"), page.comments.map { it.id })
            assertEquals("Alice", page.comments[0].author)
            assertEquals("First comment", page.comments[0].body)
            assertEquals("2025-12-01", page.comments[0].timestampLabel)
            assertEquals("匿名", page.comments[1].author)
            assertEquals("Second", page.comments[1].body)
            assertEquals("", page.comments[1].timestampLabel)
            assertEquals(1, page.nextOffset)
            assertEquals(3, page.total)
            assertNotNull(page.targets)
            assertEquals("7", page.targets!!.subjectId)
            assertEquals(setOf("11", "14"), page.targets!!.replyCounts.keys)
        }
    }

    @Test
    fun nativeRoutePlannerCoversSectionsSearchAndLanguageStreams() = runTest {
        val plugin = NhentaiSitePlugin(FakeHttpClientAdapter())

        armed {
            assertEquals(
                "https://nhentai.net/api/v2/galleries?page=2",
                plugin.resolveApiUrl(FeedRequest(SiteId.NHENTAI, page = 2)),
            )
            assertEquals(
                "https://nhentai.net/api/v2/galleries/popular",
                plugin.resolveApiUrl(FeedRequest(SiteId.NHENTAI, section = "popular")),
            )
            val search = ComicUrl.requireParse(
                plugin.resolveApiUrl(
                    FeedRequest(
                        SiteId.NHENTAI,
                        query = "artist_a",
                        scope = SearchScope.AUTHOR,
                        sort = FeedSort.POPULAR,
                        page = 3,
                    ),
                ),
            )
            assertEquals("artist:\"artist_a\"", search.queryParameter("query"))
            assertEquals("popular", search.queryParameter("sort"))
            assertEquals("3", search.queryParameter("page"))

            val filtered = ComicUrl.requireParse(
                plugin.resolveApiUrl(
                    FeedRequest(
                        SiteId.NHENTAI,
                        query = "elf",
                        language = ComicLanguage.CHINESE,
                        advancedFilters = AdvancedSearchFilters(
                            category = "doujinshi",
                            includeTags = listOf("full color"),
                            minPages = 10,
                            maxPages = 80,
                        ),
                    ),
                    excludeTags = listOf("guro"),
                ),
            )
            assertEquals(
                "elf category:doujinshi language:chinese tag:\"full color\" -tag:guro pages:>=10 pages:<=80",
                filtered.queryParameter("query"),
            )

            val jpStream = ComicUrl.requireParse(
                plugin.resolveApiUrl(
                    FeedRequest(SiteId.NHENTAI, query = "elf", language = ComicLanguage.JAPANESE),
                    excludeChinese = true,
                ),
            )
            assertEquals("elf language:japanese -language:chinese", jpStream.queryParameter("query"))
        }
    }

    @Test
    fun malformedBodiesCannotFallBackToTheKotlinExtractorWhileArmed() {
        val plugin = NhentaiSitePlugin(FakeHttpClientAdapter())

        assumeTrue(RustParsers.load())
        assertTrue("native contract must be available", RustContract.handshake())
        RustContract.setLegacyForbidden(true)
        try {
            assertThrows(IllegalStateException::class.java) {
                plugin.decodeListing("<html>challenge</html>")
            }
            assertThrows(IllegalStateException::class.java) {
                plugin.decodeGallery("""{"id":1}""")
            }
            assertThrows(IllegalStateException::class.java) {
                plugin.decodeCommentPage("<html>challenge</html>", gallery = 7, page = 1)
            }
        } finally {
            RustContract.setLegacyForbidden(false)
        }
    }
}
