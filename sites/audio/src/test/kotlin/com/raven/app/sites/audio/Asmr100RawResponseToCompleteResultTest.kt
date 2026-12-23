package com.raven.app.sites.audio

import com.raven.app.core.common.RustContract
import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteId
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * `raw_response_to_complete_result` for ASMR Online (`:sites:audio`).
 *
 * Each case feeds an unmodified upstream JSON response into the armed native path
 * (`setLegacyForbidden(true)`): any operation the native core cannot answer throws instead of
 * silently falling back to the Kotlin extractor.
 */
class Asmr100RawResponseToCompleteResultTest {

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
    fun directoryAndFeedResponsesDecodeThroughNativeParsersWhenArmed() {
        val tagsJson = """
            [
              null,
              {},
              {"name":"ABC","count":7,"i18n":{"zh-cn":{"name":"字幕"},"ja-jp":"abc","en-us":"Demo"}},
              {"name":"ASMR","count":9,"i18n":{"en-us":"Sounds"}}
            ]
        """.trimIndent()
        val vasJson = """
            [
              null,
              {},
              {"name":"Y","count":3},
              {"name":"y"},
              {"name":"A  B","count":12},
              {"name":"  ","count":5}
            ]
        """.trimIndent()
        val circlesJson = """
            [
              {"name":"Circle A","count":5},
              {"name":"Circle B","count":9}
            ]
        """.trimIndent()
        val worksJson = """
            {
              "works": [
                null,
                {"title":"no id"},
                {"id":1,"source_id":" rj01 ","title":" A  B ","duration":120,
                 "rate_average_2dp":4.5,"dl_count":999,"review_count":7,"release":"2025-10-11",
                 "has_subtitle":true,"nsfw":false,"work_attributes":"CHI_HANT",
                 "circle":{"name":"A & B","id":5},
                 "vas":[{"id":"voice-A","name":"声优A"},{"id":13,"name":"声优a"},{"id":"voice-B","name":"声优B"}],
                 "tags":[{"name":"abc","count":123,"i18n":{"zh-cn":{"name":"中文"},"ja-jp":"日本語","en-us":"ABC"}},
                         {"i18n":{"ja-jp":"か","en-us":"alias"}}]},
                {"id":2,"title":"Skip","rate_average_2dp":2.5,"duration":34}
              ],
              "pagination":{"pageSize":24,"totalCount":75}
            }
        """.trimIndent()
        val plugin = Asmr100SitePlugin(http = FakeHttpClientAdapter(), rateLimitBackoffMs = 0L)
        val request = FeedRequest(
            SiteId.ASMR100,
            page = 2,
            advancedFilters = AdvancedSearchFilters(
                minDurationMinutes = 1,
                maxDurationMinutes = 3,
                minRating = 4,
            ),
        )
        val apiBase = Asmr100SitePlugin.API_BASE

        armed {
            // op 30: /api/tags/ raw JSON.
            val tags = requireNotNull(Asmr100DirectoryParsers.rustTags(tagsJson))
            assertEquals(2, tags.size)
            assertEquals("ASMR", tags[0].id)
            assertEquals("ASMR", tags[0].title)
            assertEquals("Sounds", tags[0].subtitle)
            assertEquals("https://www.asmr-100.com/works?keyword=%24tag%3AASMR%24", tags[0].url)
            assertEquals(9, tags[0].itemCount)
            assertEquals(SearchScope.TAG, tags[0].kind)
            assertEquals("ABC", tags[1].id)
            assertEquals("字幕", tags[1].title)
            assertEquals("abc / Demo", tags[1].subtitle)
            assertEquals("https://www.asmr-100.com/works?keyword=%24tag%3AABC%24", tags[1].url)
            assertEquals(7, tags[1].itemCount)

            // op 30: /api/vas/ (op 2) and /api/circles/ (op 3) raw arrays.
            val vas = requireNotNull(Asmr100DirectoryParsers.rustAuthors(Asmr100QueryBuilder.DIR_VAS, vasJson))
            assertEquals(listOf("va:A B", "va:Y", "va:y"), vas.map { it.id })
            assertEquals("A B", vas[0].title)
            assertEquals("声优 / CV", vas[0].subtitle)
            assertEquals(12, vas[0].itemCount)
            assertEquals("https://www.asmr-100.com/works?keyword=%24va%3AA+B%24", vas[0].url)
            assertEquals(SearchScope.AUTHOR, vas[0].kind)
            assertEquals(3, vas[1].itemCount)
            assertNull(vas[2].itemCount)

            val circles = requireNotNull(
                Asmr100DirectoryParsers.rustAuthors(Asmr100QueryBuilder.DIR_CIRCLES, circlesJson),
            )
            assertEquals(listOf("circle:Circle B", "circle:Circle A"), circles.map { it.id })
            assertEquals("Circle B", circles[0].title)
            assertEquals("社团", circles[0].subtitle)
            assertEquals(9, circles[0].itemCount)
            assertEquals("https://www.asmr-100.com/works?keyword=%24circle%3ACircle+B%24", circles[0].url)
            assertEquals(5, circles[1].itemCount)

            // op 33: /api/works listing page with filters and pagination.
            val page = requireNotNull(plugin.nativeWorks(worksJson, request, 2, 77, false))
            assertEquals(1, page.items.size)
            val item = page.items.single()
            assertEquals("RJ01", item.id)
            assertEquals("A B", item.title)
            assertEquals("https://www.asmr-100.com/work/RJ01", item.url)
            assertEquals(MediaKind.AUDIO, item.kind)
            assertEquals("https://api.asmr-200.com/api/cover/1.jpg?type=240x240", item.coverUrl)
            assertEquals(120, item.durationSeconds)
            assertEquals(4.5f, requireNotNull(item.rating), 0.0f)
            assertEquals(999L, item.views)
            assertEquals(7L, item.likes)
            assertEquals("2025-10-11", item.dateLabel)
            assertEquals("繁体中文", item.language)
            assertEquals("A & B", item.author?.name)
            assertEquals("社团", item.author?.role)
            assertEquals("1", item.extra["apiId"])
            assertEquals("true", item.extra["hasSubtitle"])
            assertEquals("带字幕", item.extra["filter.字幕"])
            assertEquals("4.5 分及以上", item.extra["filter.评分"])
            assertEquals("general", item.extra["ageRating"])
            assertEquals("多人", item.extra["filter.声优"])
            assertEquals("5", item.extra["circleId"])
            assertEquals("声优A / 声优B", item.extra["vas"])
            assertEquals(4, item.tags.size)
            assertEquals("abc", item.tags[0].slug)
            assertEquals("中文", item.tags[0].label)
            assertEquals(123, item.tags[0].count)
            assertEquals("https://www.asmr-100.com/works?keyword=%24tag%3Aabc%24", item.tags[0].url)
            assertEquals("日本語", item.tags[1].slug)
            assertNull(item.tags[1].count)
            assertEquals("alias", item.tags[2].slug)
            assertNull(item.tags[2].count)
            assertEquals("か", item.tags[3].slug)
            assertEquals(3, page.nextPage)
            assertEquals(4, page.totalPages)
            assertEquals(75, page.totalCount)
            assertTrue(page.hasMore)
            assertEquals("77:3", page.nextCursor)
            assertEquals("最新音声", page.title)
            assertEquals(1, plugin.workNumericIdCache.get("RJ01"))
            assertEquals(2, plugin.workNumericIdCache.get("RJ2"))

            // op 32: feed route planning.
            val worksPlan = requireNotNull(
                Asmr100FeedPlanBuilder.nativeFeedPlan(FeedRequest(SiteId.ASMR100, page = 2), apiBase, 42),
            )
            assertEquals(
                Asmr100FeedPlan.WorksGet("$apiBase/api/works?order=release&sort=desc&page=2&pageSize=24"),
                worksPlan,
            )

            val searchPlan = requireNotNull(
                Asmr100FeedPlanBuilder.nativeFeedPlan(
                    FeedRequest(
                        SiteId.ASMR100,
                        query = "耳かき",
                        scope = SearchScope.TAG,
                        sort = FeedSort.POPULAR,
                        page = 1,
                    ),
                    apiBase,
                    42,
                ),
            ) as Asmr100FeedPlan.SearchPost
            assertNull(searchPlan.authorCircleFallbackBody)
            assertEquals("\$tag:耳かき\$", (searchPlan.body["keyword"] as JsonPrimitive).content)
            assertEquals("dl_count", (searchPlan.body["order"] as JsonPrimitive).content)
            assertEquals("desc", (searchPlan.body["sort"] as JsonPrimitive).content)
            assertEquals("1", (searchPlan.body["page"] as JsonPrimitive).content)

            val authorPlan = requireNotNull(
                Asmr100FeedPlanBuilder.nativeFeedPlan(
                    FeedRequest(SiteId.ASMR100, query = "綾瀬ゆう", scope = SearchScope.AUTHOR),
                    apiBase,
                    42,
                ),
            ) as Asmr100FeedPlan.SearchPost
            assertEquals("\$va:綾瀬ゆう\$", (authorPlan.body["keyword"] as JsonPrimitive).content)
            val fallback = requireNotNull(authorPlan.authorCircleFallbackBody)
            assertEquals("\$circle:綾瀬ゆう\$", (fallback["keyword"] as JsonPrimitive).content)
        }
    }

    @Test
    fun trackSelectionRunsThroughNativeParserWhenArmed() {
        val nodes = listOf(
            folderNode(
                "Main",
                listOf(
                    folderNode(
                        "MP3",
                        listOf(
                            trackAudioNode(
                                "01 Track.mp3",
                                "https://cdn.example.test/main/01.mp3",
                                120.0,
                                480_000L,
                            ),
                        ),
                    ),
                    folderNode(
                        "FLAC",
                        listOf(trackAudioNode("01 Track.flac", "https://cdn.example.test/main/01.flac", 120.0)),
                    ),
                    folderNode(
                        "WAV",
                        listOf(trackAudioNode("01 Track.wav", "https://cdn.example.test/main/01.wav", 120.0)),
                    ),
                ),
            ),
            folderNode(
                "Bonus",
                listOf(
                    trackAudioNode("02 Track.mp3", "https://cdn.example.test/bonus/02.mp3", 60.0),
                    trackAudioNode("02 Track.wav", "https://cdn.example.test/bonus/02.wav", 60.0),
                ),
            ),
        )

        armed {
            val summary = Asmr100TrackParser.parseTrackTree(nodes)
            assertEquals(2, summary.streams.size)
            assertEquals(listOf("MP3", "MP3"), summary.streams.map { it.quality })
            assertEquals(
                listOf(
                    "https://cdn.example.test/main/01.mp3",
                    "https://cdn.example.test/bonus/02.mp3",
                ),
                summary.streams.map { it.url },
            )
            assertEquals(listOf("audio/mpeg", "audio/mpeg"), summary.streams.map { it.mimeTypeHint })
            assertEquals("Main/MP3 · 01 Track.mp3 (02:00)", summary.streams[0].label)
            assertEquals(32000L, summary.streams[0].bandwidthBps)
            assertEquals(180, summary.totalDurationSeconds)

            assertEquals(2, summary.downloadStreams.size)
            assertEquals(listOf("FLAC", "WAV"), summary.downloadStreams.map { it.quality })
            assertEquals(listOf("audio/flac", "audio/wav"), summary.downloadStreams.map { it.mimeTypeHint })
            assertEquals(
                listOf(
                    "https://cdn.example.test/main/01.flac",
                    "https://cdn.example.test/bonus/02.wav",
                ),
                summary.downloadStreams.map { it.url },
            )
            assertTrue(summary.downloadStreams.none { it.isSiteDownload })
        }
    }

    @Test
    fun malformedJsonRefusesKotlinFallbackWhenArmed() {
        val plugin = Asmr100SitePlugin(http = FakeHttpClientAdapter(), rateLimitBackoffMs = 0L)
        val request = FeedRequest(SiteId.ASMR100)

        armed {
            // The native parsers answer malformed JSON with no frame. RustParsers.decode then
            // calls noteLegacyExecution, which throws IllegalStateException while armed, so the
            // Kotlin extractor can never run silently.
            assertThrows(IllegalStateException::class.java) {
                Asmr100DirectoryParsers.rustTags("{broken")
            }
            assertThrows(IllegalStateException::class.java) {
                Asmr100DirectoryParsers.rustAuthors(Asmr100QueryBuilder.DIR_VAS, "{broken")
            }
            assertThrows(IllegalStateException::class.java) {
                plugin.nativeWorks("{broken", request, 1, null, false)
            }
            assertThrows(IllegalStateException::class.java) {
                Asmr100DirectoryParsers.rustTags("{}")
            }
            assertThrows(IllegalStateException::class.java) {
                plugin.nativeWorks("{}", request, 1, null, false)
            }
        }
    }

    private fun folderNode(title: String, children: List<JsonObject>): JsonObject = buildJsonObject {
        put("type", "folder")
        put("title", title)
        put("children", JsonArray(children))
    }

    private fun trackAudioNode(
        title: String,
        streamUrl: String,
        durationSeconds: Double,
        size: Long? = null,
    ): JsonObject = buildJsonObject {
        put("type", "audio")
        put("title", title)
        put("mediaStreamUrl", streamUrl)
        put("duration", durationSeconds)
        if (size != null) put("size", size)
    }
}
