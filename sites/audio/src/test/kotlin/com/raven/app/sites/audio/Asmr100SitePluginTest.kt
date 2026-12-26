package com.raven.app.sites.audio

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.ResolvedLink
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class Asmr100SitePluginTest {
    @Test
    fun personalPagesValidateBeforeCachingAndRetainRawCountAfterFilters() {
        val request = FeedRequest(SiteId.ASMR100, advancedFilters = AdvancedSearchFilters(minRating = 4))
        val plugin = pluginFor(FakeHttpClientAdapter())
        fun page(current: Int) = Json.parseToJsonElement(
            """{"works":[{"id":12,"title":"A","rate_average_2dp":2.0}],
               "pagination":{"totalCount":13,"pageSize":12,"currentPage":$current}}""",
        ) as JsonObject
        if (RustParsers.available) {
            val invalid = page(2)
            try {
                plugin.nativeWorks(invalid.toString(), request, 1, null, false, invalid)
                fail("wrong page")
            } catch (error: SiteException.ParseError) {
                assertEquals(SiteId.ASMR100, error.siteId)
                assertNull(plugin.workNumericIdCache.get("RJ12"))
            }
        }
        val result = plugin.parseFeedResponse(page(1), request, 1, null, false, personal = true)
        assertTrue(result.items.isEmpty())
        assertEquals(2, result.nextPage)
        assertNull(result.title)
        assertEquals(12, plugin.workNumericIdCache.get("RJ12"))
    }

    @Test
    fun publicWorksKeepLocalizedAliasesFiltersPagingAndCacheEntries() {
        val json = """
            {"works":[null, {"title":"no id"},
              {"id":1,"source_id":" rj01 ","title":" A  B ","duration":120,"rate_average_2dp":4.5,
               "has_subtitle":true,"nsfw":false,"dl_count":999,"review_count":7,"release":"2025-10-11",
               "work_attributes":"CHI_HANT","circle":{"name":"A & B","id":5},
               "vas":[{"id":"voice-A","name":"声优A"},{"id":13,"name":"声优a"},{"id":"voice-B","name":"声优B"}],
               "tags":[{"name":"abc","count":123,"i18n":{"zh-cn":{"name":"中文"},"ja-jp":"日本語","en-us":"ABC"}},
                       {"i18n":{"ja-jp":"か","en-us":"alias"}}]},
              {"id":2,"title":"Skip","rate_average_2dp":2.5,"duration":34},
              {"id":3,"title":"C","source_id":"RJ01"},{"id":4,"title":"D","translation_info":{"lang":"kor"}}],
              "pagination":{"pageSize":24,"totalCount":75}}
        """.trimIndent()
        val request = FeedRequest(SiteId.ASMR100, page = 2, advancedFilters = AdvancedSearchFilters(
            minDurationMinutes = 1, maxDurationMinutes = 3, minRating = 4,
        ))
        val plugin = pluginFor(FakeHttpClientAdapter())
        val actual = plugin.nativeWorks(json, request, 2, 77, false)
        if (!RustParsers.available) {
            assertNull(actual)
            return
        }
        assertEquals(3, plugin.workNumericIdCache.get("RJ01"))
        assertEquals(2, plugin.workNumericIdCache.get("RJ2"))
        val expected = plugin.parseFeedResponse(Json.parseToJsonElement(json) as JsonObject, request, 2, 77, false)
        assertEquals(expected, actual)
        assertNull(plugin.nativeWorks("{}", request, 2, 77, false))
    }

    @Test
    fun nativeWorkAndDescriptionPreserveDisplayTagsCreditsAndEditions() {
        val json = """
            {"id":8,"source_id":" bj08 ","title":"Sample","circle":{"name":"Circle","id":15},
             "mainCoverUrl":"main","thumbnailCoverUrl":"small","age_category_string":"General",
             "vas":[{"id":"voice-a","name":"A"},{"id":"voice-2","name":"a"},{"name":"B"}],
             "tags":[{"name":"primary","i18n":{"zh-cn":"中文","en-us":"alias"}},{"name":"alias","count":3}],
             "translation_info":{"lang":"chi_Hans"},"release":"2024-06-01","create_date":"2024-07-01",
             "dl_count":4,"price":800,"rate_average_2dp":4.7,"review_count":3,"rate_count":19,
             "other_language_editions_in_db":[{"id":1,"title":"Original","source_id":"BJ08"},
              {"id":2,"title":"Second","lang":"ENG"},{"id":2,"title":"Duplicate"},
              {"id":3,"source_id":"rj03","title":"Third","lang":"JPN"}]}
        """.trimIndent()
        val workId = "BJ08"
        val actual = nativeWorkDetail(json, workId)
        if (!RustParsers.available) {
            assertNull(actual)
            return
        }
        requireNotNull(actual)
        val node = Json.parseToJsonElement(json) as JsonObject
        val tracks = Asmr100TrackSummary(emptyList(), emptyList(), 3, 4, 2, 3602)
        assertEquals(Asmr100Parsers.workItemFromJson(node, true), actual.item)
        assertEquals(Asmr100Parsers.voiceActorsFrom(node), actual.authors)
        assertEquals(Asmr100Parsers.parseWorkTags(node["tags"] as JsonArray, false), actual.tags)
        assertEquals(Asmr100Parsers.buildWorkCategories(node), actual.categories)
        assertEquals(Asmr100Parsers.parseRelatedEditions(node, workId), actual.editions)
        assertEquals(Asmr100Parsers.buildWorkDescription(node, workId, tracks), actual.description(tracks))
        assertNull(nativeWorkDetail("{}", workId))
    }

    @Test
    fun catalogAndSearchPlansKeepSortSeedExclusionsAndAuthorFallback() {
        val api = Asmr100Constants.API_BASE
        val builder = Asmr100FeedPlanBuilder
        val sections = listOf("latest", "recent", "subtitled", "random", "whisper", "recommend", "recommender")
        val requests = sections.flatMap { section ->
            FeedSort.entries.map { sort -> FeedRequest(SiteId.ASMR100, section = section, page = 2, sort = sort) }
        }
        val filters = AdvancedSearchFilters(
            includeTags = listOf("tag A", "tag A"), excludeTags = listOf("-tag B"),
            brand = "Studio", minDurationMinutes = 5, maxDurationMinutes = 90, minRating = 3,
        )
        for ((index, base) in requests.withIndex()) {
            val filtered = base.copy(
                query = " 声 优 ", scope = SearchScope.entries[index % SearchScope.entries.size],
                language = ComicLanguage.entries[index % ComicLanguage.entries.size], advancedFilters = filters,
            )
            for (request in listOf(base, filtered)) {
                if (RustParsers.available) assertTrue(builder.nativeFeedPlan(request, api, 123) != null)
                assertEquals(
                    builder.kotlinFeedPlan(request, api, 123) { "local-id" },
                    builder.buildFeedPlan(request, api, 123) { "local-id" },
                )
            }
        }
    }

    @Test
    fun imageOnlyWorkPreservesMetadataWithoutInventingAudio() = runBlocking {
        val http = FakeHttpClientAdapter()
        val api = Asmr100SitePlugin.API_BASE
        http.onMatching({ it.url == "$api/api/search/" }) { request ->
            com.raven.app.core.sitespi.SiteHttpResponse(200, request.url, body = searchPayload(workNode(30001)).encodeToByteArray())
        }
        http.onGet("$api/api/work/30001", body = workNode(30001).toString())
        http.onGet("$api/api/tracks/30001?v=2", body = """[{"type":"image","title":"cover.jpg"}]""")
        val detail = pluginFor(http).videoSource.loadVideoDetail("https://www.asmr-100.com/work/RJ30001")
        assertEquals("RJ30001", detail.item.id)
        assertTrue(detail.description.contains("暂无可播放音轨"))
        assertTrue(detail.streams.isEmpty())
        assertTrue(detail.downloadStreams.isEmpty())
    }


    // ---- fixtures ----

    private fun workNode(
        numericId: Int,
        title: String = "夜の耳かき",
        sourceId: String = "RJ$numericId",
        vas: List<String> = listOf("綾瀬ゆう"),
        tags: List<String> = listOf("耳かき", "ささやき"),
    ): JsonObject = buildJsonObject {
        put("id", numericId)
        put("title", title)
        put("name", "サークル名")
        put("source_id", sourceId)
        put("release", "2026-05-01")
        put("dl_count", 12345L)
        put("rate_average_2dp", 4.5)
        put("duration", 3600L)
        put("has_subtitle", true)
        put(
            "mainCoverUrl",
            "${Asmr100SitePlugin.API_BASE}/api/cover/$numericId.jpg?type=main",
        )
        put(
            "thumbnailCoverUrl",
            "${Asmr100SitePlugin.API_BASE}/api/cover/$numericId.jpg?type=thumbnail",
        )
        put("vas", buildJsonArray {
            vas.forEach { name -> add(buildJsonObject { put("name", name) }) }
        })
        put("tags", buildJsonArray {
            tags.forEach { name -> add(buildJsonObject { put("name", name) }) }
        })
        put("circle", buildJsonObject { put("name", "サークル名") })
    }

    private fun worksPayload(vararg nodes: JsonObject): String =
        buildJsonObject {
            put("works", JsonArray(nodes.toList()))
            putJsonObject("pagination") {
                put("currentPage", 1)
                put("pageSize", Asmr100SitePlugin.PAGE_SIZE)
                put("totalCount", 50)
            }
        }.toString()

    private fun trackNode(
        title: String,
        url: String,
        durationSeconds: Double = 300.0,
    ): JsonObject = buildJsonObject {
        put("type", "audio")
        put("title", title)
        put("mediaStreamUrl", url)
        put("mediaDownloadUrl", url)
        put("duration", durationSeconds)
        put("size", 1024L)
    }

    private fun folderNode(title: String, children: List<JsonObject>): JsonObject = buildJsonObject {
        put("type", "folder")
        put("title", title)
        put("children", JsonArray(children))
    }

    private fun searchPayload(vararg nodes: JsonObject): String = worksPayload(*nodes)

    private fun pluginFor(http: FakeHttpClientAdapter): Asmr100SitePlugin =
        Asmr100SitePlugin(http = http, rateLimitBackoffMs = 0L)

    // ---- feed & search ----

    @Test
    fun `parses works list into audio media items`() = runBlocking {
        val http = FakeHttpClientAdapter()
        http.onGet(
            url = "${Asmr100SitePlugin.API_BASE}/api/works?order=release&sort=desc&page=1&pageSize=24",
            body = worksPayload(workNode(10001), workNode(10002, title = "朝のささやき")),
        )
        val plugin = pluginFor(http)
        val page = plugin.feedSource.loadFeed(
            FeedRequest(siteId = SiteId.ASMR100, sort = FeedSort.NEWEST),
        )
        assertEquals(2, page.items.size)
        val first = page.items.first()
        assertEquals(MediaKind.AUDIO, first.kind)
        assertEquals("RJ10001", first.id)
        assertEquals("https://www.asmr-100.com/work/RJ10001", first.url)
        assertEquals("10001", first.extra[Asmr100SitePlugin.EXTRA_API_ID])
        assertEquals("耳かき", first.tags.first().label)
        assertEquals(4.5f, first.rating)
        assertEquals("サークル名", first.author?.name)
        assertTrue(page.hasMore)
        assertEquals(3, page.totalPages)
    }

    @Test
    fun `search posts keyword payload and parses results`() = runBlocking {
        val http = FakeHttpClientAdapter()
        http.onMatching(
            predicate = { request ->
                request.url == "${Asmr100SitePlugin.API_BASE}/api/search/" &&
                    request.method == com.raven.app.core.sitespi.SiteHttpMethod.POST &&
                    request.body?.toString(Charsets.UTF_8).orEmpty().contains("\"keyword\":\"耳かき\"")
            },
            responder = { request ->
                com.raven.app.core.sitespi.SiteHttpResponse(
                    code = 200,
                    finalUrl = request.url,
                    body = searchPayload(workNode(20001, title = "耳かきラジオ")).toByteArray(),
                )
            },
        )
        val plugin = pluginFor(http)
        val page = plugin.searchSource.search(
            FeedRequest(siteId = SiteId.ASMR100, query = "耳かき", sort = FeedSort.NEWEST),
        )
        assertEquals(1, page.items.size)
        assertEquals("耳かきラジオ", page.items.first().title)
    }

    @Test
    fun `raises ParseError when works payload lacks array`() = runBlocking {
        val http = FakeHttpClientAdapter()
        http.onGet(
            url = "${Asmr100SitePlugin.API_BASE}/api/works?order=release&sort=desc&page=1&pageSize=24",
            body = "{}",
        )
        val plugin = pluginFor(http)
        try {
            plugin.feedSource.loadFeed(FeedRequest(siteId = SiteId.ASMR100))
            fail("Expected SiteException.ParseError")
        } catch (expected: SiteException.ParseError) {
            assertEquals(SiteId.ASMR100, expected.siteId)
        }
    }

    // ---- detail & tracks ----

    @Test
    fun `resolves rj id and flattens tracks preferring mp3`() = runBlocking {
        val http = FakeHttpClientAdapter()
        http.onMatching(
            predicate = { it.url == "${Asmr100SitePlugin.API_BASE}/api/search/" },
            responder = { request ->
                com.raven.app.core.sitespi.SiteHttpResponse(
                    code = 200,
                    finalUrl = request.url,
                    body = searchPayload(workNode(30001)).toByteArray(),
                )
            },
        )
        http.onGet(
            url = "${Asmr100SitePlugin.API_BASE}/api/work/30001",
            body = workNode(30001).toString(),
        )
        http.onGet(
            url = "${Asmr100SitePlugin.API_BASE}/api/tracks/30001?v=2",
            body = buildJsonObject {
                put("type", "folder")
                put("title", "root")
                put(
                    "children",
                    JsonArray(
                        listOf(
                            folderNode(
                                "本編",
                                listOf(
                                    folderNode(
                                        "MP3",
                                        listOf(
                                            trackNode("1. 嫉妬.mp3", "https://raw.example.one/media/1.mp3"),
                                            trackNode("2. 耳かき.mp3", "https://raw.example.one/media/2.mp3"),
                                        ),
                                    ),
                                    folderNode(
                                        "WAV",
                                        listOf(
                                            trackNode("1. 嫉妬.wav", "https://raw.example.one/media/1.wav"),
                                            trackNode("2. 耳かき.wav", "https://raw.example.one/media/2.wav"),
                                        ),
                                    ),
                                ),
                            ),
                        ),
                    ),
                )
            }.toString(),
        )
        val plugin = pluginFor(http)
        val detail = plugin.videoSource.loadVideoDetail("https://www.asmr-100.com/work/RJ30001?ref=share")
        assertEquals(MediaKind.AUDIO, detail.item.kind)
        assertEquals("RJ30001", detail.item.id)
        assertEquals("30001", detail.item.extra[Asmr100SitePlugin.EXTRA_API_ID])
        assertEquals(2, detail.streams.size)
        assertEquals("MP3", detail.streams.first().quality)
        assertEquals("audio/mpeg", detail.streams.first().mimeTypeHint)
        assertTrue(detail.streams.first().label.contains("本編"))
        assertEquals("綾瀬ゆう", detail.authors.first().name)
    }

    @Test
    fun `tracks payload with array root and image nodes still yields audio streams`() = runBlocking {
        val http = FakeHttpClientAdapter()
        http.onMatching(
            predicate = { it.url == "${Asmr100SitePlugin.API_BASE}/api/search/" },
            responder = { request ->
                com.raven.app.core.sitespi.SiteHttpResponse(
                    code = 200,
                    finalUrl = request.url,
                    body = searchPayload(workNode(40001)).toByteArray(),
                )
            },
        )
        http.onGet(
            url = "${Asmr100SitePlugin.API_BASE}/api/work/40001",
            body = workNode(40001).toString(),
        )
        // 2026-11 实测：部分作品音轨根是数组，且含 bonus 图片节点。
        http.onGet(
            url = "${Asmr100SitePlugin.API_BASE}/api/tracks/40001?v=2",
            body = JsonArray(
                listOf(
                    buildJsonObject {
                        put("type", "image")
                        put("title", "超高画質全裸差分イラスト.png")
                        put("mediaStreamUrl", "https://raw.example.one/media/illust.png")
                    },
                    folderNode(
                        "音声",
                        listOf(trackNode("01 本編.mp3", "https://raw.example.one/media/01.mp3")),
                    ),
                ),
            ).toString(),
        )
        val plugin = pluginFor(http)
        val detail = plugin.videoSource.loadVideoDetail("https://www.asmr-100.com/work/RJ40001")
        assertEquals(1, detail.streams.size)
        assertEquals("https://raw.example.one/media/01.mp3", detail.streams.first().url)
        assertEquals("audio/mpeg", detail.streams.first().mimeTypeHint)
    }

    @Test
    fun `flattenAudioTracks keeps same-named tracks across distinct content folders`() {
        val root = listOf(
            folderNode(
                "SE有",
                listOf(trackNode("01.mp3", "https://raw.example.one/se-on/01.mp3")),
            ),
            folderNode(
                "SE無",
                listOf(trackNode("01.mp3", "https://raw.example.one/se-off/01.mp3")),
            ),
        )
        val tracks = Asmr100SitePlugin.flattenAudioTracks(root)
        assertEquals(2, tracks.size)
        assertTrue(tracks[0].label.contains("SE有"))
        assertTrue(tracks[1].label.contains("SE無"))
    }

    @Test
    fun `detail raises ParseError for unknown rj id`() = runBlocking {
        val http = FakeHttpClientAdapter()
        http.onMatching(
            predicate = { it.url == "${Asmr100SitePlugin.API_BASE}/api/search/" },
            responder = { request ->
                com.raven.app.core.sitespi.SiteHttpResponse(
                    code = 200,
                    finalUrl = request.url,
                    body = buildJsonObject {
                        put("works", JsonArray(emptyList()))
                        putJsonObject("pagination") {
                            put("totalCount", 0)
                        }
                    }.toString().toByteArray(),
                )
            },
        )
        val plugin = pluginFor(http)
        try {
            plugin.videoSource.loadVideoDetail("https://www.asmr-100.com/work/RJ99999")
            fail("Expected SiteException.ParseError")
        } catch (expected: SiteException.ParseError) {
            assertTrue(expected.message.orEmpty().contains("RJ99999"))
        }
    }

    // ---- link resolution ----

    @Test
    fun `resolves share links to audio and feed routes`() {
        val plugin = pluginFor(FakeHttpClientAdapter())
        val workLink = plugin.linkResolver.resolve("https://www.asmr-100.com/work/RJ398605?utm=x")
        assertTrue(workLink is ResolvedLink.Audio)
        assertEquals("RJ398605", (workLink as ResolvedLink.Audio).id)

        val listLink = plugin.linkResolver.resolve(
            "https://www.asmr-100.com/works?keyword=%E8%80%B3%E3%81%8B%E3%81%8D",
        )
        assertTrue(listLink is ResolvedLink.Feed)
        assertEquals("耳かき", (listLink as ResolvedLink.Feed).request.query)

        assertNull(plugin.linkResolver.resolve("https://unrelated.example.com/work/RJ1"))
        assertTrue(plugin.linkResolver.canHandle("https://asmr-100.com/work/RJ398605"))
        assertEquals(
            "https://www.asmr-100.com/work/RJ398605",
            plugin.linkResolver.canonicalize("https://asmr-100.com/work/RJ398605"),
        )
    }

    // ---- pure helpers ----

    @Test
    fun `order mapping and work id extraction stay stable`() {
        assertEquals(
            "dl_count" to "desc",
            Asmr100SitePlugin.orderSortFor(FeedSort.POPULAR),
        )
        assertEquals(
            "rate_average_2dp" to "desc",
            Asmr100SitePlugin.orderSortFor(FeedSort.RATING),
        )
        assertEquals(
            "release" to "asc",
            Asmr100SitePlugin.orderSortFor(FeedSort.OLDEST),
        )
        assertEquals("RJ01714306", Asmr100SitePlugin.extractWorkId("/work/RJ01714306"))
        assertEquals(null, Asmr100SitePlugin.extractWorkId("https://www.asmr-100.com/works"))
        assertEquals("audio/wav", Asmr100SitePlugin.audioMimeHint("WAV"))
    }

    @Test
    fun `home parses localized tags and search preserves native negative keyword results`() = runBlocking {
        val http = FakeHttpClientAdapter()
        val taggedWork = buildJsonObject {
            put("id", 50001)
            put("title", "多语标签测试")
            put("name", "测试社团")
            put("source_id", "RJ50001")
            put("release", "2026-05-02")
            put("dl_count", 100L)
            put("duration", 1200L)
            put("tags", buildJsonArray {
                add(
                    buildJsonObject {
                        put("name", "耳舐め")
                        putJsonObject("i18n") {
                            putJsonObject("zh-cn") { put("name", "舔耳") }
                            putJsonObject("en-us") { put("name", "Ear Licking") }
                        }
                    },
                )
            })
        }
        val cleanWork = workNode(50002, title = "纯白噪音", tags = listOf("雨音"))
        http.onGet(
            url = "${Asmr100SitePlugin.API_BASE}/api/works?order=release&sort=desc&page=1&pageSize=24",
            body = worksPayload(taggedWork, cleanWork),
        )
        http.onGet(
            url = "${Asmr100SitePlugin.API_BASE}/api/works?order=dl_count&sort=desc&page=1&pageSize=24",
            body = worksPayload(taggedWork, cleanWork),
        )
        http.onMatching(
            predicate = { request ->
                request.url == "${Asmr100SitePlugin.API_BASE}/api/search/" &&
                    request.body?.toString(Charsets.UTF_8).orEmpty().contains("\"keyword\":\"\$-tag:舔耳\$\"")
            },
            responder = { request ->
                com.raven.app.core.sitespi.SiteHttpResponse(
                    code = 200,
                    finalUrl = request.url,
                    body = worksPayload(taggedWork, cleanWork).toByteArray(),
                )
            },
        )
        val plugin = pluginFor(http)
        assertTrue(plugin.descriptor.hasCapability(SiteCapability.LISTING_TAGS))
        assertTrue(plugin.descriptor.hasCapability(SiteCapability.SERVER_EXCLUDE_TAGS))
        assertTrue(listOf(SearchScope.ALL, SearchScope.TAG, SearchScope.AUTHOR).all { plugin.searchSource.supportsExcludeTags(it) })
        assertFalse(plugin.searchSource.supportsExcludeTags(SearchScope.CHARACTER))

        val homeAll = plugin.feedSource.loadHome()
        val parsedTags = homeAll.primaryFeedPage!!.items.first { it.id == "RJ50001" }.tags
        assertTrue(parsedTags.any { it.slug == "耳舐め" && it.label == "舔耳" })
        assertTrue(parsedTags.any { it.slug == "Ear Licking" })

        val request = FeedRequest(
            siteId = SiteId.ASMR100,
            advancedFilters = AdvancedSearchFilters(excludeTags = listOf("舔耳")),
        )
        val search = plugin.searchSource.search(request)
        assertEquals(listOf("RJ50001", "RJ50002"), search.items.map { it.id })
        val unsupportedScope = plugin.searchSource.search(request.copy(scope = SearchScope.CHARACTER))
        assertEquals(listOf("RJ50001", "RJ50002"), unsupportedScope.items.map { it.id })

        // CancellationException thrown in popular branch must propagate instead of being swallowed
        val cancelHttp = FakeHttpClientAdapter()
        cancelHttp.onMatching(
            predicate = { it.url.contains("order=dl_count") },
            responder = { throw kotlinx.coroutines.CancellationException("cancelled") },
        )
        cancelHttp.onGet(
            url = "${Asmr100SitePlugin.API_BASE}/api/works?order=release&sort=desc&page=1&pageSize=24",
            body = worksPayload(cleanWork),
        )
        val cancelPlugin = pluginFor(cancelHttp)
        var caughtCancel = false
        try {
            cancelPlugin.feedSource.loadHome()
        } catch (_: kotlinx.coroutines.CancellationException) {
            caughtCancel = true
        }
        assertTrue("Expected CancellationException to propagate from loadHome", caughtCancel)
    }
}
