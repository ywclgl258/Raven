package com.raven.app.sites.audio

import com.raven.app.core.model.AdvancedFilterField
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteHttpResponse
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class Asmr100FeaturesTest {

    private fun richWorkNode(
        numericId: Int,
        sourceId: String = "RJ0$numericId",
        title: String = "【简体中文版】深夜耳语助眠",
        circleName: String = "原初の白",
        circleId: Int = 1005704,
        vas: List<String> = listOf("乙倉ゆい", "雲八はち"),
        duration: Long = 3660L,
        rate: Double = 4.85,
        rateCount: Int = 252,
        dlCount: Long = 7960L,
        reviewCount: Int = 12,
        price: Int = 1320,
        hasSubtitle: Boolean = true,
        ageCategory: String = "adult",
        lang: String = "CHI_HANS",
        otherEditions: List<Triple<Int, String, String>> = emptyList(),
    ): JsonObject = buildJsonObject {
        put("id", numericId)
        put("source_id", sourceId)
        put("title", title)
        put("circle_id", circleId)
        put("name", circleName)
        put("release", "2026-10-02")
        put("create_date", "2026-11-01")
        put("dl_count", dlCount)
        put("price", price)
        put("review_count", reviewCount)
        put("rate_count", rateCount)
        put("rate_average_2dp", rate)
        put("duration", duration)
        put("has_subtitle", hasSubtitle)
        put("age_category_string", ageCategory)
        put("nsfw", ageCategory == "adult")
        put("mainCoverUrl", "${Asmr100SitePlugin.API_BASE}/api/cover/$numericId.jpg?type=main")
        put("thumbnailCoverUrl", "${Asmr100SitePlugin.API_BASE}/api/cover/$numericId.jpg?type=240x240")
        putJsonObject("circle") {
            put("id", circleId)
            put("name", circleName)
        }
        putJsonObject("translation_info") {
            put("lang", lang)
        }
        put("vas", buildJsonArray {
            vas.forEach { name -> add(buildJsonObject { put("name", name) }) }
        })
        put("tags", buildJsonArray {
            add(buildJsonObject {
                put("id", 4)
                put("name", "纯爱/甜蜜")
                putJsonObject("i18n") {
                    putJsonObject("en-us") { put("name", "Lovey Dovey") }
                    putJsonObject("ja-jp") { put("name", "ラブラブ/あまあま") }
                    // Real ASMR Online edge case: zh-cn equals ja-jp while top-level name is Chinese.
                    putJsonObject("zh-cn") { put("name", "ラブラブ/あまあま") }
                }
            })
            add(buildJsonObject {
                put("id", 497)
                put("name", "ASMR")
                putJsonObject("i18n") {
                    putJsonObject("en-us") { put("name", "ASMR") }
                    putJsonObject("ja-jp") { put("name", "ASMR") }
                    putJsonObject("zh-cn") { put("name", "ASMR") }
                }
            })
        })
        put("other_language_editions_in_db", buildJsonArray {
            otherEditions.forEach { (edId, edWorkId, edLang) ->
                add(buildJsonObject {
                    put("id", edId)
                    put("source_id", edWorkId)
                    put("lang", edLang)
                    put("title", "关联版本 $edWorkId")
                })
            }
        })
    }

    private fun worksPayload(vararg nodes: JsonObject, totalCount: Int = nodes.size): String =
        buildJsonObject {
            put("works", JsonArray(nodes.toList()))
            putJsonObject("pagination") {
                put("currentPage", 1)
                put("pageSize", Asmr100SitePlugin.PAGE_SIZE)
                put("totalCount", totalCount)
            }
        }.toString()

    private fun pluginFor(http: FakeHttpClientAdapter, seed: Int = 777): Asmr100SitePlugin =
        Asmr100SitePlugin(http = http, rateLimitBackoffMs = 0L, randomSeedProvider = { seed })

    // ---- descriptor & capabilities ----

    @Test
    fun `descriptor advertises rich capabilities, sections, sorts, scopes, and filters`() {
        val desc = Asmr100SitePlugin.DESCRIPTOR
        assertTrue(desc.hasCapability(SiteCapability.DIRECTORY))
        assertTrue(desc.hasCapability(SiteCapability.ADVANCED_SEARCH))
        assertTrue(desc.hasCapability(SiteCapability.RELATED))
        assertTrue(desc.hasCapability(SiteCapability.MIRRORS))
        assertTrue(desc.hasCapability(SiteCapability.LANGUAGE_FILTER))
        assertTrue(desc.hasCapability(SiteCapability.SERVER_EXCLUDE_TAGS))
        assertEquals(
            setOf(SearchScope.ALL, SearchScope.TAG, SearchScope.AUTHOR),
            desc.searchScopes.toSet(),
        )
        assertTrue(AdvancedFilterField.INCLUDE_TAGS in desc.supportedFilters)
        assertTrue(AdvancedFilterField.EXCLUDE_TAGS in desc.supportedFilters)
        assertTrue(AdvancedFilterField.CATEGORY in desc.supportedFilters)
        assertTrue(AdvancedFilterField.BRAND in desc.supportedFilters)
        assertTrue(AdvancedFilterField.DURATION in desc.supportedFilters)
        assertTrue(AdvancedFilterField.RATING in desc.supportedFilters)
        assertTrue(AdvancedFilterField.LANGUAGE in desc.supportedFilters)
        assertTrue(desc.sections.any { it.isDirectory && it.id == "tags" })
        assertTrue(desc.sections.any { it.isDirectory && it.id == "vas" })
        assertTrue(desc.sections.any { it.isDirectory && it.id == "circles" })
        assertTrue(desc.sections.any { !it.isDirectory && it.id == "subtitled" })
        assertTrue(desc.sections.any { !it.isDirectory && it.id == "recommender" })
    }

    // ---- rich home & explore sections ----

    @Test
    fun `loadHome populates recommender, subtitled, top-rated, and latest sections`() = runBlocking {
        val http = FakeHttpClientAdapter()
        http.onGet(
            url = "${Asmr100SitePlugin.API_BASE}/api/works?order=release&sort=desc&page=1&pageSize=24",
            body = worksPayload(richWorkNode(1001, title = "最新1")),
        )
        http.onPost("${Asmr100SitePlugin.API_BASE}/api/recommender/popular") { req ->
            SiteHttpResponse(200, req.url, body = worksPayload(richWorkNode(2001, title = "推荐1")).toByteArray())
        }
        http.onGet(
            url = "${Asmr100SitePlugin.API_BASE}/api/works?order=dl_count&sort=desc&page=1&pageSize=24&subtitle=1",
            body = worksPayload(richWorkNode(3001, title = "字幕1")),
        )
        http.onGet(
            url = "${Asmr100SitePlugin.API_BASE}/api/works?order=rate_average_2dp&sort=desc&page=1&pageSize=24",
            body = worksPayload(richWorkNode(4001, title = "高分1")),
        )

        val home = pluginFor(http).feedSource.loadHome()
        assertEquals(listOf("top-popular", "subtitled", "top-rated", "latest"), home.sections.map { it.id })
        assertEquals("热门推荐", home.sections[0].title)
        assertTrue(home.sections[0].isRanked)
        assertEquals("带字幕精选", home.sections[1].title)
        assertEquals("高分精选", home.sections[2].title)
        assertTrue(home.heroItems.map { it.id }.containsAll(listOf("RJ02001", "RJ03001", "RJ01001")))
    }

    @Test
    fun `explore sections map to verified endpoints and stable random seed across pages`() = runBlocking {
        val http = FakeHttpClientAdapter()
        http.onGet(
            url = "${Asmr100SitePlugin.API_BASE}/api/works?order=create_date&sort=desc&page=1&pageSize=24",
            body = worksPayload(richWorkNode(5001)),
        )
        http.onGet(
            url = "${Asmr100SitePlugin.API_BASE}/api/works?order=betterRandom&sort=desc&page=1&pageSize=24&seed=777",
            body = worksPayload(richWorkNode(5002), totalCount = 50),
        )
        http.onGet(
            url = "${Asmr100SitePlugin.API_BASE}/api/works?order=betterRandom&sort=desc&page=2&pageSize=24&seed=777",
            body = worksPayload(richWorkNode(5003), totalCount = 50),
        )

        val plugin = pluginFor(http, seed = 777)
        val recent = plugin.feedSource.loadFeed(FeedRequest(SiteId.ASMR100, section = "recent"))
        assertEquals("最近收录", recent.title)
        assertEquals(1, recent.items.size)

        val rand1 = plugin.feedSource.loadFeed(FeedRequest(SiteId.ASMR100, section = "random", page = 1))
        val rand2 = plugin.feedSource.loadFeed(FeedRequest(SiteId.ASMR100, section = "random", page = 2))
        assertEquals("RJ05002", rand1.items.first().id)
        assertEquals("RJ05003", rand2.items.first().id)
    }

    // ---- scopes & advanced filters ----

    @Test
    fun `builds Kikoeru DSL tokens for tag, author, circle, language, duration, rating, and excludes`() {
        val request = FeedRequest(
            siteId = SiteId.ASMR100,
            query = "耳かき",
            scope = SearchScope.TAG,
            category = "subtitled",
            language = ComicLanguage.CHINESE,
            sort = FeedSort.DURATION,
            advancedFilters = AdvancedSearchFilters(
                includeTags = listOf("ささやき", "bad\$tag"),
                excludeTags = listOf("BL", "-NTR"),
                brand = "072LABO",
                minDurationMinutes = 30,
                maxDurationMinutes = 120,
                minRating = 4,
            ),
        )
        val plan = Asmr100QueryBuilder.buildFeedPlan(request)
        assertTrue(plan is Asmr100FeedPlan.SearchPost)
        val body = (plan as Asmr100FeedPlan.SearchPost).body.toString()
        assertTrue(body.contains("\$tag:耳かき\$"))
        assertTrue(body.contains("\$lang:CHI\$"))
        assertTrue(body.contains("\$tag:ささやき\$"))
        assertTrue(body.contains("\$tag:badtag\$"))
        assertTrue(body.contains("\$-tag:BL\$"))
        assertTrue(body.contains("\$-tag:NTR\$"))
        assertTrue(body.contains("\$circle:072LABO\$"))
        assertTrue(body.contains("\$duration:30m\$"))
        assertTrue(body.contains("\$-duration:120m\$"))
        assertTrue(body.contains("\$rate:4\$"))
        assertTrue(body.contains("\"subtitle\":1"))
        assertTrue(body.contains("\"order\":\"duration\""))
    }

    @Test
    fun `author scope tries va first and falls back to circle when va has zero hits`() = runBlocking {
        val http = FakeHttpClientAdapter()
        http.onMatching(
            predicate = { it.url.endsWith("/api/search/") && it.body?.toString(Charsets.UTF_8).orEmpty().contains("\$va:072LABO\$") },
            responder = { req -> SiteHttpResponse(200, req.url, body = worksPayload(totalCount = 0).toByteArray()) },
        )
        http.onMatching(
            predicate = { it.url.endsWith("/api/search/") && it.body?.toString(Charsets.UTF_8).orEmpty().contains("\$circle:072LABO\$") },
            responder = { req ->
                val pageNum = if (req.body?.toString(Charsets.UTF_8).orEmpty().contains("\"page\":2")) 2 else 1
                SiteHttpResponse(
                    200,
                    req.url,
                    body = worksPayload(richWorkNode(6000 + pageNum, circleName = "072LABO"), totalCount = 40).toByteArray(),
                )
            },
        )

        val plugin = pluginFor(http)
        val p1 = plugin.searchSource.search(FeedRequest(SiteId.ASMR100, query = "072LABO", scope = SearchScope.AUTHOR, page = 1))
        assertEquals(listOf("RJ06001"), p1.items.map { it.id })

        // Page 2 should go directly to $circle:072LABO$ using the cached fallback decision.
        val beforeCount = http.requests.size
        val p2 = plugin.searchSource.search(FeedRequest(SiteId.ASMR100, query = "072LABO", scope = SearchScope.AUTHOR, page = 2))
        assertEquals(listOf("RJ06002"), p2.items.map { it.id })
        assertEquals(beforeCount + 1, http.requests.size)
        assertTrue(http.requests.last().body?.toString(Charsets.UTF_8).orEmpty().contains("\$circle:072LABO\$"))
    }

    // ---- directory source ----

    @Test
    fun `directorySource loads, sorts by count, filters, paginates, and caches tags, vas, and circles`() = runBlocking {
        val http = FakeHttpClientAdapter()
        http.onGet(
            url = "${Asmr100SitePlugin.API_BASE}/api/tags/",
            body = buildJsonArray {
                add(buildJsonObject {
                    put("id", 1)
                    put("name", "低频标签")
                    put("count", 5)
                    putJsonObject("i18n") {
                        putJsonObject("en-us") { put("name", "Rare") }
                    }
                })
                add(buildJsonObject {
                    put("id", 4)
                    put("name", "纯爱/甜蜜")
                    put("count", 9800)
                    putJsonObject("i18n") {
                        putJsonObject("ja-jp") { put("name", "ラブラブ/あまあま") }
                        putJsonObject("zh-cn") { put("name", "ラブラブ/あまあま") }
                        putJsonObject("en-us") { put("name", "Lovey Dovey") }
                    }
                })
            }.toString(),
        )
        http.onGet(
            url = "${Asmr100SitePlugin.API_BASE}/api/vas/",
            body = buildJsonArray {
                add(buildJsonObject { put("id", "uuid-1"); put("name", "新人CV"); put("count", 2) })
                add(buildJsonObject { put("id", "uuid-2"); put("name", "乙倉ゆい"); put("count", 76) })
            }.toString(),
        )
        http.onGet(
            url = "${Asmr100SitePlugin.API_BASE}/api/circles/",
            body = buildJsonArray {
                add(buildJsonObject { put("id", 37739); put("name", "072LABO"); put("count", 109) })
            }.toString(),
        )

        val plugin = pluginFor(http)
        assertEquals(listOf("tags", "vas", "circles"), plugin.directorySource.directorySections().map { it.id })

        val tags = plugin.directorySource.loadDirectory("tags", page = 1)
        assertEquals(2, tags.size)
        // Highest count first, and top-level Chinese name preserved over Japanese zh-cn overwrite!
        assertEquals("纯爱/甜蜜", tags[0].title)
        assertEquals(9800, tags[0].itemCount)
        assertEquals(SearchScope.TAG, tags[0].kind)
        assertTrue(tags[0].subtitle.contains("ラブラブ"))

        // Second call hits cache (no additional HTTP request) and filters by English subtitle.
        val reqsBefore = http.requests.size
        val filtered = plugin.directorySource.loadDirectory("tags", page = 1, query = "lovey")
        assertEquals(reqsBefore, http.requests.size)
        assertEquals(listOf("纯爱/甜蜜"), filtered.map { it.title })
        assertTrue(plugin.directorySource.loadDirectory("tags", page = 2).isEmpty())

        val vas = plugin.directorySource.loadDirectory("vas", page = 1)
        assertEquals("乙倉ゆい", vas.first().title)
        assertEquals("va:乙倉ゆい", vas.first().id)

        val circles = plugin.directorySource.loadDirectory("circles", page = 1)
        assertEquals("072LABO", circles.first().title)
        assertEquals("circle:072LABO", circles.first().id)
    }

    // ---- rich detail, subtitles, download streams, BJ/VJ, caching, related ----

    @Test
    fun `detail supports BJ work id, matches vtt subtitles, exposes download streams, description, and related`() = runBlocking {
        val http = FakeHttpClientAdapter()
        val work = richWorkNode(
            numericId = 100000064,
            sourceId = "BJ01164695",
            otherEditions = listOf(Triple(1671143, "RJ01671143", "日本語")),
        )
        http.onMatching(
            predicate = { it.url.endsWith("/api/search/") && it.body?.toString(Charsets.UTF_8).orEmpty().contains("BJ01164695") },
            responder = { req -> SiteHttpResponse(200, req.url, body = worksPayload(work).toByteArray()) },
        )
        http.onMatching(
            predicate = { it.url.endsWith("/api/search/") && it.body?.toString(Charsets.UTF_8).orEmpty().contains("\$va:乙倉ゆい\$") },
            responder = { req ->
                SiteHttpResponse(
                    200,
                    req.url,
                    body = worksPayload(work, richWorkNode(1728509, sourceId = "RJ01728509", title = "同声优推荐")).toByteArray(),
                )
            },
        )
        http.onGet(
            url = "${Asmr100SitePlugin.API_BASE}/api/work/100000064",
            body = work.toString(),
        )
        http.onGet(
            url = "${Asmr100SitePlugin.API_BASE}/api/tracks/100000064?v=2",
            body = buildJsonArray {
                add(buildJsonObject {
                    put("type", "folder")
                    put("title", "MP3")
                    put("children", buildJsonArray {
                        add(buildJsonObject {
                            put("type", "audio")
                            put("title", "Track01.mp3")
                            put("duration", 342.4)
                            put("size", 5_472_000L)
                            put("mediaStreamUrl", "https://raw.kiko-play-niptan.one/stream/Track01.mp3")
                            put("mediaDownloadUrl", "https://raw.kiko-play-niptan.one/dl/Track01.mp3")
                        })
                    })
                })
                add(buildJsonObject {
                    put("type", "folder")
                    put("title", "WAV")
                    put("children", buildJsonArray {
                        add(buildJsonObject {
                            put("type", "audio")
                            put("title", "Track01.wav")
                            put("duration", 342.4)
                            put("size", 50_000_000L)
                            put("mediaStreamUrl", "https://raw.kiko-play-niptan.one/stream/Track01.wav")
                            put("mediaDownloadUrl", "https://raw.kiko-play-niptan.one/dl/Track01.wav")
                        })
                        add(buildJsonObject {
                            put("type", "text")
                            put("title", "Track01.wav.vtt")
                            put("mediaStreamUrl", "https://api.asmr-200.com/api/media/stream/100000064/1")
                        })
                    })
                })
                add(buildJsonObject {
                    put("type", "text")
                    put("title", "台本.txt")
                    put("mediaStreamUrl", "https://api.asmr-200.com/api/media/stream/100000064/2")
                })
                add(buildJsonObject {
                    put("type", "image")
                    put("title", "特典.png")
                    put("mediaStreamUrl", "https://raw.kiko-play-niptan.one/stream/bonus.png")
                })
            }.toString(),
        )

        val plugin = pluginFor(http)
        val detail = plugin.videoSource.loadVideoDetail("https://www.asmr.one/work/BJ01164695")
        assertEquals("BJ01164695", detail.item.id)
        assertTrue(detail.item.coverUrl.contains("type=main"))
        assertEquals(1, detail.streams.size)
        // Streaming prefers MP3, displays subtitle badge + clock duration without extra " · " separator.
        assertEquals("MP3", detail.streams.first().quality)
        assertEquals("MP3 · Track01.mp3 [字幕] (05:42)", detail.streams.first().label)
        assertNotNull(detail.streams.first().bandwidthBps)
        // Download stream prefers lossless WAV download URL.
        assertEquals(1, detail.downloadStreams.size)
        assertEquals("WAV", detail.downloadStreams.first().quality)
        assertEquals("https://raw.kiko-play-niptan.one/dl/Track01.wav", detail.downloadStreams.first().url)
        // Clean deduplicated Chinese tags on detail (no duplicate English/Japanese chips).
        assertEquals(listOf("纯爱/甜蜜", "ASMR"), detail.tags.map { it.label })
        // Rich metadata description.
        assertTrue(detail.description.contains("BJ01164695"))
        assertTrue(detail.description.contains("含字幕"))
        assertTrue(detail.description.contains("1 份字幕"))
        assertTrue(detail.description.contains("1 份台本"))
        assertTrue(detail.description.contains("1 张特典图"))
        assertTrue(detail.description.contains("RJ01671143"))
        // Categories populated.
        assertTrue(detail.categories.any { it.label == "R18" })
        assertTrue(detail.categories.any { it.label == "带字幕" })
        // Related includes both other-language edition and same-CV work, excluding self.
        assertEquals(listOf("RJ01671143", "RJ01728509"), detail.related.map { it.id })

        // refreshStreams reuses cached numericId without calling /api/search/ again.
        val searchCallsBefore = http.requests.count { it.url.endsWith("/api/search/") }
        val refreshed = plugin.videoSource.refreshStreams("https://www.asmr-100.com/work/BJ01164695")
        assertEquals(1, refreshed.size)
        assertEquals(searchCallsBefore, http.requests.count { it.url.endsWith("/api/search/") })
    }

    // ---- link resolver & failover ----

    @Test
    fun `linkResolver handles mirrors, BJ and VJ works, DSL tags, vas, circles, subtitle, and directories`() {
        val plugin = pluginFor(FakeHttpClientAdapter())

        val mirrorWork = plugin.linkResolver.resolve("https://asmr.one/work/VJ01005847")
        assertTrue(mirrorWork is ResolvedLink.Audio)
        assertEquals("VJ01005847", (mirrorWork as ResolvedLink.Audio).id)
        assertEquals("https://www.asmr-100.com/work/VJ01005847", mirrorWork.canonicalUrl)

        val tagLink = plugin.linkResolver.resolve("https://www.asmr-200.com/works?keyword=%24tag%3AASMR%24&subtitle=1&order=dl_count")
        assertTrue(tagLink is ResolvedLink.Feed)
        val tagReq = (tagLink as ResolvedLink.Feed).request
        assertEquals(SearchScope.TAG, tagReq.scope)
        assertEquals("ASMR", tagReq.query)
        assertEquals("subtitled", tagReq.category)
        assertEquals(FeedSort.POPULAR, tagReq.sort)

        val vaLink = plugin.linkResolver.resolve("https://www.asmr-100.com/works?keyword=%24va%3A%E4%B9%99%E5%80%89%E3%82%86%E3%81%84%24")
        val vaReq = (vaLink as ResolvedLink.Feed).request
        assertEquals(SearchScope.AUTHOR, vaReq.scope)
        assertEquals("va:乙倉ゆい", vaReq.query)

        val circleLink = plugin.linkResolver.resolve("https://www.asmr-300.com/works?keyword=%24circle%3A072LABO%24")
        val circleReq = (circleLink as ResolvedLink.Feed).request
        assertEquals(SearchScope.AUTHOR, circleReq.scope)
        assertEquals("circle:072LABO", circleReq.query)

        val dirLink = plugin.linkResolver.resolve("https://www.asmr-100.com/vas")
        assertTrue(dirLink is ResolvedLink.Directory)
        assertEquals("vas", (dirLink as ResolvedLink.Directory).section)
    }

    @Test
    fun `API transport fails over across backup nodes on HTML challenge and stops immediately on 404`() = runBlocking {
        val http = FakeHttpClientAdapter()
        http.onGet(
            url = "https://api.asmr-200.com/api/works?order=release&sort=desc&page=1&pageSize=24",
            code = 200,
            body = "<html><body>Just a moment...</body></html>",
        )
        http.onGet(
            url = "https://api.asmr-300.com/api/works?order=release&sort=desc&page=1&pageSize=24",
            code = 200,
            body = worksPayload(richWorkNode(9001)),
        )
        val page = pluginFor(http).feedSource.loadFeed(FeedRequest(SiteId.ASMR100, sort = FeedSort.NEWEST))
        assertEquals(listOf("RJ09001"), page.items.map { it.id })
        assertEquals(2, http.requests.size)

        // HTTP 404 should throw NotFound immediately without trying backup nodes.
        val notFoundHttp = FakeHttpClientAdapter()
        notFoundHttp.onGet(
            url = "https://api.asmr-200.com/api/works?order=release&sort=desc&page=1&pageSize=24",
            code = 404,
            body = "Not found",
        )
        try {
            pluginFor(notFoundHttp).feedSource.loadFeed(FeedRequest(SiteId.ASMR100, sort = FeedSort.NEWEST))
            fail("Expected SiteException.NotFound")
        } catch (expected: SiteException.NotFound) {
            assertEquals(1, notFoundHttp.requests.size)
        }
    }

    @Test
    fun `order mapping covers all verified Kikoeru sort keys`() {
        assertEquals("rate_count" to "desc", Asmr100SitePlugin.orderSortFor(FeedSort.TRENDING))
        assertEquals("review_count" to "desc", Asmr100SitePlugin.orderSortFor(FeedSort.LIKES))
        assertEquals("duration" to "desc", Asmr100SitePlugin.orderSortFor(FeedSort.DURATION))
        assertEquals("betterRandom" to "desc", Asmr100SitePlugin.orderSortFor(FeedSort.RANDOM))
        assertEquals("create_date" to "desc", Asmr100QueryBuilder.orderSortFor(FeedSort.DEFAULT, "recent"))
        assertFalse(Asmr100SitePlugin.looksLikeJson("<html>error</html>"))
    }
}
