package com.raven.app.sites.video

import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.suspendRunCatching
import java.util.Locale
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.add

internal data class MissavRecombeePage(val items: List<MediaItem>, val hasMore: Boolean)
internal data class MissavSearchResult(val recommId: String, val page: MissavRecombeePage)

/**
 * Fallback client-side Recombee search used by MissAV search pages when server-side HTML renders
 * only the Alpine.js/Recombee container (`window.recombeeClient.send(new recombee.SearchItems(...))`).
 */
internal class MissavRecombeeSearch(
    private val http: HttpClientAdapter,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val userIdProvider: () -> String = { UUID.randomUUID().toString() },
) {
    private data class RecombeeConfig(val database: String, val token: String, val baseUri: String)

    @Volatile
    private var cachedConfig: RecombeeConfig? = null
    private val configMutex = Mutex()

    private val recommIds = object : LinkedHashMap<Pair<String, Int>, String>(MAX_RECOMM_PAGES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<String, Int>, String>?): Boolean =
            size > MAX_RECOMM_PAGES
    }

    suspend fun search(
        query: String,
        page: Int,
        html: String,
        assetOrigin: String,
        mirrors: List<String>,
    ): List<MediaItem> = searchPage(query, page, html, assetOrigin, mirrors).items

    suspend fun searchPage(
        query: String,
        page: Int,
        html: String,
        assetOrigin: String,
        mirrors: List<String>,
    ): MissavRecombeePage = suspendRunCatching {
        val config = resolveConfig(html, assetOrigin) ?: return@suspendRunCatching MissavRecombeePage(emptyList(), false)
        val normalizedQuery = query.trim()
        if (normalizedQuery.isEmpty()) return@suspendRunCatching MissavRecombeePage(emptyList(), false)
        val previousId = if (page > 1) synchronized(recommIds) { recommIds[normalizedQuery to (page - 1)] } else null
        if (page > 1 && previousId.isNullOrBlank()) return@suspendRunCatching MissavRecombeePage(emptyList(), false)
        val (path, payload) = buildRequestSpec(config.database, normalizedQuery, previousId)
        val ts = (clockMs() / 1_000L).coerceAtLeast(1L)
        val unsigned = "$path?frontend_timestamp=$ts"
        val signature = signHmacSha1(config.token, unsigned)
        val endpoint = "https://${config.baseUri}$unsigned&frontend_sign=$signature"
        val response = http.execute(
            SiteHttpRequest(
                url = endpoint,
                siteId = SiteId.MISSAV,
                method = SiteHttpMethod.POST,
                kind = SiteRequestKind.API,
                headers = mapOf(
                    "Accept" to "application/json",
                    "Origin" to assetOrigin,
                    "Referer" to "$assetOrigin/",
                ),
                body = payload.toByteArray(Charsets.UTF_8),
                contentType = "application/json; charset=utf-8",
                allowCookies = false,
                allowCache = false,
            ),
        )
        if (!response.isSuccessful) {
            RavenLog.w(TAG, "Recombee search HTTP ${response.code}")
            return@suspendRunCatching MissavRecombeePage(emptyList(), false)
        }
        parseSearchResponse(response.bodyText(), normalizedQuery, page, extractCdnOrigin(html), mirrors)
    }.onFailure { error ->
        RavenLog.w(TAG, "Recombee search unavailable: ${error.javaClass.simpleName}")
    }.getOrElse { MissavRecombeePage(emptyList(), false) }

    private suspend fun resolveConfig(html: String, assetOrigin: String): RecombeeConfig? {
        cachedConfig?.let { return it }
        return configMutex.withLock {
            cachedConfig?.let { return@withLock it }
            parseConfigFromText(html)?.let { config ->
                cachedConfig = config
                return@withLock config
            }
            val scriptRel = scriptSrcRegex.find(html)?.groupValues?.getOrNull(1) ?: return@withLock null
            val scriptUrl = VideoSiteSupport.resolveAbsolute(assetOrigin, scriptRel)
            if (scriptUrl.isBlank()) return@withLock null
            val response = http.execute(
                SiteHttpRequest(
                    url = scriptUrl,
                    siteId = SiteId.MISSAV,
                    method = SiteHttpMethod.GET,
                    kind = SiteRequestKind.API,
                    headers = mapOf("Referer" to "$assetOrigin/"),
                    allowCookies = false,
                    allowCache = true,
                ),
            )
            if (!response.isSuccessful) return@withLock null
            parseConfigFromText(response.bodyText())?.also { cachedConfig = it }
        }
    }

    private fun buildRequestSpec(database: String, query: String, previousId: String?): Pair<String, String> {
        if (!previousId.isNullOrBlank()) {
            val payload = buildJsonObject {
                put("count", PAGE_SIZE)
                put("cascadeCreate", true)
            }.toString()
            return "/$database/recomms/next/items/$previousId" to payload
        }
        val payload = buildJsonObject {
            put("searchQuery", query)
            put("count", PAGE_SIZE)
            put("scenario", "search")
            put("cascadeCreate", true)
            put("returnProperties", true)
            putJsonArray("includedProperties") {
                listOf(
                    "title_zh",
                    "title",
                    "duration",
                    "has_chinese_subtitle",
                    "has_english_subtitle",
                    "is_uncensored_leak",
                    "dm",
                ).forEach { add(it) }
            }
        }.toString()
        return "/$database/search/users/${userIdProvider()}/items/" to payload
    }

    private fun parseSearchResponse(
        body: String,
        normalizedQuery: String,
        page: Int,
        cdnOrigin: String,
        mirrors: List<String>,
    ): MissavRecombeePage {
        val result = nativeResponse(body, cdnOrigin, mirrors) ?: kotlinResponse(body, cdnOrigin, mirrors)
        if (result.recommId.isNotBlank()) {
            synchronized(recommIds) { recommIds[normalizedQuery to page] = result.recommId }
        }
        return result.page
    }

    internal fun nativeResponse(body: String, cdnOrigin: String, mirrors: List<String>): MissavSearchResult? =
        RustParsers.request(147, {
            int(PAGE_SIZE)
            text(body)
        }) {
            val recommId = text()
            val hasMore = flag()
            val items = buildList {
                while (hasRemaining()) {
                    val id = text()
                    val title = text()
                    val badge = text()
                    val duration = if (flag()) int() else null
                    val canonical = MissavRoutes.canonicalVideoUrl("${MissavSitePlugin.BASE_URL}/$id", mirrors = mirrors)
                        ?: continue
                    add(searchItem(id, title, badge, duration, canonical, cdnOrigin))
                }
            }
            MissavSearchResult(recommId, MissavRecombeePage(items, hasMore))
        }

    internal fun kotlinResponse(body: String, cdnOrigin: String, mirrors: List<String>): MissavSearchResult {
        val root = json.parseToJsonElement(body).jsonObject
        val recommId = root["recommId"]?.jsonPrimitive?.content.orEmpty()
        val recomms = root["recomms"]?.jsonArray ?: return MissavSearchResult(
            recommId, MissavRecombeePage(emptyList(), false),
        )
        val rawCount = recomms.size
        val items = recomms.mapNotNull { elem ->
            val obj = elem.jsonObject
            val id = obj["id"]?.jsonPrimitive?.content?.trim().orEmpty()
            if (id.isBlank()) return@mapNotNull null
            val canonical = MissavRoutes.canonicalVideoUrl("${MissavSitePlugin.BASE_URL}/$id", mirrors = mirrors)
                ?: return@mapNotNull null
            val values = obj["values"] as? JsonObject ?: JsonObject(emptyMap())
            val titleText = values["title_zh"]?.jsonPrimitive?.content.orEmpty()
                .ifBlank { values["title"]?.jsonPrimitive?.content.orEmpty() }
            val displayCode = id.uppercase(Locale.ROOT)
                .replace("-UNCENSORED-LEAK", "")
                .replace("-CHINESE-SUBTITLE", "")
                .replace("-ENGLISH-SUBTITLE", "")
            val title = listOf(displayCode, titleText).filter { it.isNotBlank() }.joinToString(" ")
            val badge = when {
                values["has_chinese_subtitle"]?.jsonPrimitive?.booleanOrNull == true -> "中文字幕"
                values["is_uncensored_leak"]?.jsonPrimitive?.booleanOrNull == true -> "无码流出"
                else -> null
            }
            searchItem(id, title.ifBlank { id }, badge, values["duration"]?.jsonPrimitive?.intOrNull, canonical, cdnOrigin)
        }
        return MissavSearchResult(recommId, MissavRecombeePage(items, rawCount >= PAGE_SIZE))
    }

    private fun searchItem(
        id: String,
        title: String,
        badge: String?,
        duration: Int?,
        canonical: String,
        cdnOrigin: String,
    ): MediaItem = MediaItem(
        siteId = SiteId.MISSAV,
        id = id,
        url = canonical,
        kind = MediaKind.VIDEO,
        title = title,
        coverUrl = "$cdnOrigin/$id/cover-t.jpg",
        durationSeconds = duration,
        previewUrl = "$cdnOrigin/$id/preview.mp4",
        extra = buildMap { if (!badge.isNullOrBlank()) putVideoBadge(badge) },
    )

    private fun parseConfigFromText(text: String): RecombeeConfig? {
        val match = apiClientRegex.find(text) ?: return null
        return RecombeeConfig(
            database = match.groupValues[1],
            token = match.groupValues[2],
            baseUri = match.groupValues[3],
        )
    }

    private fun extractCdnOrigin(html: String): String =
        cdnOriginRegex.find(html)?.groupValues?.getOrNull(1)?.trimEnd('/') ?: DEFAULT_CDN_ORIGIN

    private fun signHmacSha1(token: String, message: String): String {
        val mac = Mac.getInstance("HmacSHA1")
        mac.init(SecretKeySpec(token.toByteArray(Charsets.UTF_8), "HmacSHA1"))
        return mac.doFinal(message.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val TAG = "MissavRecombeeSearch"
        private const val DEFAULT_CDN_ORIGIN = "https://d-surrit.mrstcdn.store"
        private const val MAX_RECOMM_PAGES = 16
        const val PAGE_SIZE: Int = 24

        private val json = Json { ignoreUnknownKeys = true }
        private val scriptSrcRegex = Regex("""<script\b[^>]*\bsrc\s*=\s*"([^"]*/build/assets/app[^"]*\.js)"""")
        private val apiClientRegex = Regex("""new\s+[A-Za-z0-9_$.]+\.ApiClient\(\s*"([^"]+)"\s*,\s*"([^"]+)"\s*,\s*\{\s*baseUri:\s*"([^"]+)"""")
        private val cdnOriginRegex = Regex("""cdnUrl\s*\(\s*path\s*\)\s*\{\s*return\s*`(https?://[^`$]+)\$""")

        fun isRecombeeSearchPage(html: String): Boolean =
            html.contains("recombee.SearchItems") || html.contains("videoSearchRecommend")
    }
}
