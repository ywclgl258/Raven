package com.raven.app.sites.audio

import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.model.AdvancedFilterField
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.AuthMode
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteSessionStore
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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

    private fun pluginFor(
        http: FakeHttpClientAdapter,
        seed: Int = 777,
        sessionStore: SiteSessionStore = InMemorySiteSessionStore(),
        recommenderUuidProvider: () -> String = { "11111111-2222-4333-8444-555555555555" },
    ): Asmr100SitePlugin = Asmr100SitePlugin(
        http = http,
        sessionStore = sessionStore,
        rateLimitBackoffMs = 0L,
        randomSeedProvider = { seed },
        recommenderUuidProvider = recommenderUuidProvider,
    )

    // ---- descriptor & capabilities ----

    @Test
    fun `descriptor advertises rich capabilities, sections, sorts, scopes, and filters`() {
        val desc = Asmr100SitePlugin.DESCRIPTOR
        assertTrue(desc.hasCapability(SiteCapability.DIRECTORY))
        assertTrue(desc.hasCapability(SiteCapability.ADVANCED_SEARCH))
        assertTrue(desc.hasCapability(SiteCapability.RELATED))
        assertTrue(desc.hasCapability(SiteCapability.AUTH))
        assertTrue(desc.hasCapability(SiteCapability.MIRRORS))
        assertTrue(desc.hasCapability(SiteCapability.LANGUAGE_FILTER))
        assertTrue(desc.hasCapability(SiteCapability.SERVER_EXCLUDE_TAGS))
        assertFalse(desc.networkProfile.requiresAuthGate)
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
        assertTrue(desc.sections.any { !it.isDirectory && it.id == "recommender" && it.title == "热门作品" })
        assertTrue(desc.sections.any { !it.isDirectory && it.id == "recommend" && it.requiresAuth && it.title == "推荐作品" })
    }

    // ---- rich home & explore sections ----

    @Test
    fun `loadHome populates popular, distinct recommend, subtitled, top-rated, and latest sections`() = runBlocking {
        val http = FakeHttpClientAdapter()
        http.onGet(
            url = "${Asmr100SitePlugin.API_BASE}/api/works?order=release&sort=desc&page=1&pageSize=24",
            body = worksPayload(richWorkNode(1001, title = "最新1")),
        )
        http.onPost("${Asmr100SitePlugin.API_BASE}/api/recommender/popular") { req ->
            SiteHttpResponse(200, req.url, body = worksPayload(richWorkNode(2001, title = "热门1")).toByteArray())
        }
        http.onPost("${Asmr100SitePlugin.API_BASE}/api/recommender/recommend-for-user") { req ->
            SiteHttpResponse(200, req.url, body = worksPayload(richWorkNode(2501, title = "推荐1")).toByteArray())
        }
        http.onGet(
            url = "${Asmr100SitePlugin.API_BASE}/api/works?order=dl_count&sort=desc&page=1&pageSize=24&subtitle=1",
            body = worksPayload(richWorkNode(3001, title = "字幕1")),
        )
        http.onGet(
            url = "${Asmr100SitePlugin.API_BASE}/api/works?order=rate_average_2dp&sort=desc&page=1&pageSize=24",
            body = worksPayload(richWorkNode(4001, title = "高分1")),
        )

        val session = InMemorySiteSessionStore().apply { saveBearerToken(SiteId.ASMR100, "test") }
        val home = pluginFor(http, sessionStore = session).feedSource.loadHome()
        assertEquals(
            listOf("top-popular", "recommended", "subtitled", "top-rated", "latest"),
            home.sections.map { it.id },
        )
        assertEquals("热门作品", home.sections[0].title)
        assertTrue(home.sections[0].isRanked)
        assertEquals("推荐作品", home.sections[1].title)
        assertEquals("recommend", home.sections[1].seeAllRequest?.section)
        assertEquals("带字幕精选", home.sections[2].title)
        assertEquals("高分精选", home.sections[3].title)
        assertTrue(home.heroItems.map { it.id }.containsAll(listOf("RJ02001", "RJ02501", "RJ03001", "RJ01001")))
    }

    @Test
    fun `loadHome suppresses duplicate recommended shelf on cold start while direct recommend feed works`() = runBlocking {
        val http = FakeHttpClientAdapter()
        val sharedTop3 = arrayOf(
            richWorkNode(2001, title = "热门1"),
            richWorkNode(2002, title = "热门2"),
            richWorkNode(2003, title = "热门3"),
        )
        http.onGet(
            url = "${Asmr100SitePlugin.API_BASE}/api/works?order=release&sort=desc&page=1&pageSize=24",
            body = worksPayload(richWorkNode(1001, title = "最新1")),
        )
        http.onPost("${Asmr100SitePlugin.API_BASE}/api/recommender/popular") { req ->
            SiteHttpResponse(200, req.url, body = worksPayload(*sharedTop3, totalCount = 100).toByteArray())
        }
        http.onPost("${Asmr100SitePlugin.API_BASE}/api/recommender/recommend-for-user") { req ->
            SiteHttpResponse(200, req.url, body = worksPayload(*sharedTop3, totalCount = 100).toByteArray())
        }

        val sessionStore = InMemorySiteSessionStore()
        val plugin = pluginFor(http, sessionStore = sessionStore)
        val anonymous = plugin.feedSource.loadHome()
        assertEquals(listOf("top-popular", "latest"), anonymous.sections.map { it.id })
        assertTrue(http.requests.none { it.url.endsWith("/recommend-for-user") })
        sessionStore.saveBearerToken(SiteId.ASMR100, "test")
        val home = plugin.feedSource.loadHome()
        assertEquals(listOf("top-popular", "latest"), home.sections.map { it.id })

        val page1 = plugin.feedSource.loadFeed(FeedRequest(SiteId.ASMR100, section = "recommend", page = 1))
        val page2 = plugin.feedSource.loadFeed(FeedRequest(SiteId.ASMR100, section = "recommend", page = 2))
        assertEquals("推荐作品", page1.title)
        assertEquals(3, page1.items.size)
        assertTrue(page1.hasMore)
        assertEquals(2, page1.nextPage)
        assertEquals(3, page2.items.size)
        assertTrue(sessionStore.hasSession(SiteId.ASMR100))

        val recommendPayloads = http.requests
            .filter { it.url.endsWith("/api/recommender/recommend-for-user") }
            .map { Json.parseToJsonElement(it.body!!.toString(Charsets.UTF_8)).jsonObject }
        assertTrue(recommendPayloads.size >= 3)
        assertTrue(
            recommendPayloads.all {
                it["recommenderUuid"]?.jsonPrimitive?.content == "11111111-2222-4333-8444-555555555555"
            },
        )
    }

    @Test
    fun `popular and recommend forward language and subtitle filters without search exclusions`() = runBlocking {
        val http = FakeHttpClientAdapter()
        http.onPost("${Asmr100SitePlugin.API_BASE}/api/recommender/popular") { req ->
            SiteHttpResponse(200, req.url, body = worksPayload(richWorkNode(7001, title = "中文热门"), totalCount = 39).toByteArray())
        }
        http.onPost("${Asmr100SitePlugin.API_BASE}/api/recommender/recommend-for-user") { req ->
            val bodyStr = req.body?.toString(Charsets.UTF_8).orEmpty()
            if (bodyStr.contains("\"page\":2")) {
                SiteHttpResponse(200, req.url, body = worksPayload(totalCount = 0).toByteArray())
            } else {
                SiteHttpResponse(200, req.url, body = worksPayload(richWorkNode(7002, title = "中文推荐"), totalCount = 39).toByteArray())
            }
        }

        val plugin = pluginFor(http)
        val filteredPopular = plugin.feedSource.loadFeed(
            FeedRequest(
                siteId = SiteId.ASMR100,
                section = "recommender",
                language = ComicLanguage.CHINESE,
                advancedFilters = AdvancedSearchFilters(
                    category = "subtitled",
                    excludeTags = listOf("BL"),
                ),
            ),
        )
        assertEquals("热门作品", filteredPopular.title)
        assertEquals(listOf("RJ07001"), filteredPopular.items.map { it.id })
        val popularReqBody = Json.parseToJsonElement(
            http.requests.last { it.url.endsWith("/api/recommender/popular") }.body!!.toString(Charsets.UTF_8),
        ).jsonObject
        assertEquals("\$lang:CHI\$", popularReqBody["keyword"]!!.jsonPrimitive.content)
        assertEquals("1", popularReqBody["subtitle"]!!.jsonPrimitive.content)

        val filteredRecommend = plugin.feedSource.loadFeed(
            FeedRequest(
                siteId = SiteId.ASMR100,
                section = "recommend",
                language = ComicLanguage.CHINESE,
                advancedFilters = AdvancedSearchFilters(
                    category = "subtitled",
                    excludeTags = listOf("NTR"),
                ),
            ),
        )
        assertEquals("推荐作品", filteredRecommend.title)
        assertEquals(listOf("RJ07002"), filteredRecommend.items.map { it.id })
        val recReqBody = Json.parseToJsonElement(
            http.requests.last { it.url.endsWith("/api/recommender/recommend-for-user") }.body!!.toString(Charsets.UTF_8),
        ).jsonObject
        assertEquals("\$lang:CHI\$", recReqBody["keyword"]!!.jsonPrimitive.content)
        assertEquals("1", recReqBody["subtitle"]!!.jsonPrimitive.content)
        assertEquals("11111111-2222-4333-8444-555555555555", recReqBody["recommenderUuid"]!!.jsonPrimitive.content)

        // Empty works response returns empty FeedPage cleanly without ParseError.
        val emptyRecommend = plugin.feedSource.loadFeed(
            FeedRequest(siteId = SiteId.ASMR100, section = "recommend", page = 2),
        )
        assertTrue(emptyRecommend.items.isEmpty())
        assertFalse(emptyRecommend.hasMore)

        // Supported sorts lock to TRENDING on both popular and recommend sections.
        assertEquals(
            listOf(FeedSort.TRENDING),
            plugin.feedSource.supportedSorts(FeedRequest(SiteId.ASMR100, section = "recommender")),
        )
        assertEquals(
            listOf(FeedSort.TRENDING),
            plugin.feedSource.supportedSorts(FeedRequest(SiteId.ASMR100, section = "recommend")),
        )

        // HTTP 401 on recommend-for-user maps to SiteException.AuthRequired immediately without backup retries.
        val unauthorizedHttp = FakeHttpClientAdapter()
        unauthorizedHttp.onPost("${Asmr100SitePlugin.API_BASE}/api/recommender/recommend-for-user") { req ->
            SiteHttpResponse(401, req.url, body = """{"error":"Unauthorized"}""".toByteArray())
        }
        try {
            pluginFor(unauthorizedHttp).feedSource.loadFeed(FeedRequest(SiteId.ASMR100, section = "recommend"))
            fail("Expected SiteException.AuthRequired")
        } catch (expected: SiteException.AuthRequired) {
            assertEquals(SiteId.ASMR100, expected.siteId)
            assertEquals(1, unauthorizedHttp.requests.size)
        }
    }

    @Test
    fun `authProvider logs in via api auth me, syncs recommenderUuid, isolates Bearer to apiHosts, and resets on logout`() = runBlocking {
        val http = FakeHttpClientAdapter()
        http.onPost("${Asmr100SitePlugin.API_BASE}/api/auth/me") { req ->
            val payload = Json.parseToJsonElement(req.body!!.toString(Charsets.UTF_8)).jsonObject
            when (payload["name"]?.jsonPrimitive?.content) {
                "alice" -> SiteHttpResponse(
                    200,
                    req.url,
                    body = buildJsonObject {
                        put("token", "jwt-alice-token")
                        putJsonObject("user") {
                            put("name", "alice")
                            put("recommenderUuid", "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee")
                        }
                    }.toString().toByteArray(),
                )
                "guest" -> SiteHttpResponse(
                    200,
                    req.url,
                    body = buildJsonObject {
                        put("token", "jwt-guest-token")
                        putJsonObject("user") {
                            put("name", "guest")
                            put("recommenderUuid", "99999999-9999-4999-8999-999999999999")
                        }
                    }.toString().toByteArray(),
                )
                else -> SiteHttpResponse(401, req.url, body = """{"error":"用户名或密码错误."}""".toByteArray())
            }
        }
        http.onPost("${Asmr100SitePlugin.API_BASE}/api/recommender/recommend-for-user") { req ->
            SiteHttpResponse(200, req.url, body = worksPayload(richWorkNode(8001, title = "专属推荐")).toByteArray())
        }

        val sessionStore = InMemorySiteSessionStore()
        var anonCounter = 0
        val plugin = pluginFor(
            http = http,
            sessionStore = sessionStore,
            recommenderUuidProvider = { "anon-uuid-${++anonCounter}" },
        )
        assertEquals(AuthMode.JwtBearer, plugin.authProvider.mode)
        assertFalse(plugin.authProvider.requiresAuthGate)
        assertFalse(plugin.authProvider.currentAuthState().isAuthenticated)

        // Wrong credentials -> AuthRequired.
        try {
            plugin.authProvider.loginWithCredentials("bob", "wrong")
            fail("Expected SiteException.AuthRequired")
        } catch (expected: SiteException.AuthRequired) {
            assertEquals(SiteId.ASMR100, expected.siteId)
        }

        // Valid login persists JWT and syncs account recommenderUuid, using isolated non-retryable POST.
        val authState = plugin.authProvider.loginWithCredentials("alice", "secret")
        assertTrue(authState.isAuthenticated)
        assertEquals("alice", authState.username)
        assertEquals("jwt-alice-token", sessionStore.getBearerToken(SiteId.ASMR100))
        val loginReq = http.requests.last { it.url.endsWith("/api/auth/me") }
        assertFalse(loginReq.allowRetry)
        assertEquals(RequestSessionScope.ISOLATED, loginReq.sessionScope)

        // Bearer token is strictly isolated to apiHosts and omitted on login POST, web host, and media CDN.
        val apiHeaders = plugin.authProvider.decorateRequestHeaders(
            SiteHttpRequest(url = "https://api.asmr-200.com/api/recommender/recommend-for-user", siteId = SiteId.ASMR100),
            host = "api.asmr-200.com",
        )
        assertEquals("Bearer jwt-alice-token", apiHeaders["Authorization"])
        assertTrue(
            plugin.authProvider.decorateRequestHeaders(
                SiteHttpRequest(
                    url = "https://api.asmr-200.com/api/auth/me",
                    siteId = SiteId.ASMR100,
                    method = SiteHttpMethod.POST,
                    sessionScope = RequestSessionScope.ISOLATED,
                ),
                host = "api.asmr-200.com",
            ).isEmpty(),
        )
        assertTrue(
            plugin.authProvider.decorateRequestHeaders(
                SiteHttpRequest(url = "https://raw.kiko-play-niptan.one/stream/1.mp3", siteId = SiteId.ASMR100),
                host = "raw.kiko-play-niptan.one",
            ).isEmpty(),
        )

        // Subsequent recommend-for-user call uses alice's account recommenderUuid.
        plugin.feedSource.loadFeed(FeedRequest(SiteId.ASMR100, section = "recommend"))
        val signedRecBody = Json.parseToJsonElement(
            http.requests.last { it.url.endsWith("/api/recommender/recommend-for-user") }.body!!.toString(Charsets.UTF_8),
        ).jsonObject
        assertEquals("aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee", signedRecBody["recommenderUuid"]!!.jsonPrimitive.content)

        // Switching directly from alice to guest without logout clears alice's stale recommenderUuid.
        val directGuestState = plugin.authProvider.loginWithCredentials("guest", "guest")
        assertTrue(directGuestState.isAuthenticated)
        assertEquals("guest", directGuestState.username)
        assertEquals(null, sessionStore.getSecret(SiteId.ASMR100, Asmr100AuthProvider.SECRET_RECOMMENDER_UUID))
        plugin.feedSource.loadFeed(FeedRequest(SiteId.ASMR100, section = "recommend"))
        val directGuestRecBody = Json.parseToJsonElement(
            http.requests.last { it.url.endsWith("/api/recommender/recommend-for-user") }.body!!.toString(Charsets.UTF_8),
        ).jsonObject
        assertEquals("anon-uuid-1", directGuestRecBody["recommenderUuid"]!!.jsonPrimitive.content)

        // Logout clears token & recommenderUuid, rotating to a fresh anonymous UUID.
        plugin.authProvider.logout()
        assertFalse(plugin.authProvider.currentAuthState().isAuthenticated)
        plugin.feedSource.loadFeed(FeedRequest(SiteId.ASMR100, section = "recommend"))
        val afterLogoutRecBody = Json.parseToJsonElement(
            http.requests.last { it.url.endsWith("/api/recommender/recommend-for-user") }.body!!.toString(Charsets.UTF_8),
        ).jsonObject
        assertEquals("anon-uuid-2", afterLogoutRecBody["recommenderUuid"]!!.jsonPrimitive.content)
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

        http.onGet(
            url = "${Asmr100SitePlugin.API_BASE}/api/works?order=betterRandom&sort=desc&page=1&pageSize=24&seed=888",
            body = worksPayload(richWorkNode(5004), totalCount = 50),
        )
        val seeds = listOf(777, 888).iterator()
        val plugin = Asmr100SitePlugin(http, randomSeedProvider = seeds::next)
        val recent = plugin.feedSource.loadFeed(FeedRequest(SiteId.ASMR100, section = "recent"))
        assertEquals("最近收录", recent.title)
        assertEquals(1, recent.items.size)

        val random = FeedRequest(SiteId.ASMR100, section = "random")
        val rand1 = plugin.feedSource.loadFeed(random)
        val other = plugin.feedSource.loadFeed(random)
        assertTrue(rand1.nextCursor != other.nextCursor)
        val rand2 = plugin.feedSource.loadFeed(random.copy(page = 2, cursor = rand1.nextCursor))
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
        val request = FeedRequest(SiteId.ASMR100, query = "072LABO", scope = SearchScope.AUTHOR)
        val p1 = plugin.searchSource.search(request)
        assertEquals(listOf("RJ06001"), p1.items.map { it.id })

        val pageTwo = request.copy(page = 2)
        val differentSearches = listOf(
            pageTwo.copy(language = ComicLanguage.JAPANESE) to "\$lang:JPN\$",
            pageTwo.copy(advancedFilters = AdvancedSearchFilters(excludeTags = listOf("BL"))) to "\$-tag:BL\$",
        )
        for ((otherSearch, token) in differentSearches) {
            val beforeCount = http.requests.size
            assertEquals(listOf("RJ06002"), plugin.searchSource.search(otherSearch).items.map { it.id })
            assertEquals(beforeCount + 3, http.requests.size)
            val body = http.requests.last().body?.toString(Charsets.UTF_8).orEmpty()
            assertTrue(body.contains("\$circle:072LABO\$"))
            assertTrue(body.contains(token))
        }

        // The original search still pages directly through its circle results.
        val beforeCount = http.requests.size
        val p2 = plugin.searchSource.search(pageTwo)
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
        assertTrue(plugin.descriptor.hasCapability(SiteCapability.NATIVE_AUDIO_DOWNLOADS))
        assertFalse(detail.streams.single().isSiteDownload)
        assertEquals(listOf("WAV", "MP3"), detail.downloadStreams.map { it.quality })
        assertTrue(detail.downloadStreams.all { it.isSiteDownload })
        assertTrue(detail.downloadStreams.all { stream ->
            UrlSanitizer.extractHost(stream.url)?.let(plugin.descriptor::matchesMediaHost) == true
        })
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

    @Test
    fun `only supplied HTTPS audio files are offered as native downloads`() {
        val media = "https://raw.kiko-play-niptan.one"
        val audio = listOf(
            "Original.mp3" to "$media/download/Original.flac?signature=fixture",
            "Opaque.wav" to "$media/api/media/download/2",
            "Stream-only.mp3" to null,
            "Cleartext.mp3" to "http://raw.kiko-play-niptan.one/dl/Cleartext.mp3",
            "Playlist.mp3" to "$media/dl/Playlist.m3u8",
            "Video.mp3" to "$media/dl/Video.mp4",
        ).map { (title, downloadUrl) ->
            buildJsonObject {
                put("type", "audio")
                put("title", title)
                put("mediaStreamUrl", "$media/stream/$title")
                downloadUrl?.let { put("mediaDownloadUrl", it) }
            }
        }
        val summary = Asmr100TrackParser.parseTrackTree(audio)

        assertEquals(audio.size, summary.streams.size)
        assertTrue(summary.streams.none { it.isSiteDownload })
        val native = summary.downloadStreams.filter { it.isSiteDownload }
        assertEquals(listOf("Original", "Opaque"), native.map { it.label })
        assertEquals(listOf("audio/flac", "audio/wav"), native.map { it.mimeTypeHint })
        assertEquals("$media/download/Original.flac?signature=fixture", native.first().url)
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

        val popularLink = plugin.linkResolver.resolve("https://www.asmr-100.com/popular?page=2&subtitle=1")
        assertTrue(popularLink is ResolvedLink.Feed)
        val popularReq = (popularLink as ResolvedLink.Feed).request
        assertEquals("recommender", popularReq.section)
        assertEquals("subtitled", popularReq.category)
        assertEquals(FeedSort.TRENDING, popularReq.sort)
        assertEquals(2, popularReq.page)

        val recommendLink = plugin.linkResolver.resolve("https://asmr.one/recommend?page=3&keyword=%24tag%3AASMR%24")
        assertTrue(recommendLink is ResolvedLink.Feed)
        val recommendReq = (recommendLink as ResolvedLink.Feed).request
        assertEquals("recommend", recommendReq.section)
        assertEquals(FeedSort.TRENDING, recommendReq.sort)
        assertEquals(3, recommendReq.page)
        assertEquals(SearchScope.TAG, recommendReq.scope)
        assertEquals("ASMR", recommendReq.query)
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
