package com.raven.app.sites.audio

import com.raven.app.core.model.DirectoryEntry
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.suspendRunCatching
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.io.IOException
import java.util.Locale
import com.raven.app.core.sitespi.stringOrNull
import com.raven.app.core.sitespi.safeInt
import com.raven.app.core.sitespi.safeArray

// ---- directory, related works & ID lookup ----

internal suspend fun Asmr100SitePlugin.loadAllDirectoryEntries(section: String): List<DirectoryEntry> {
    directoryCache.get(section)?.let { return it }
    val path = when (section) {
        Asmr100QueryBuilder.DIR_TAGS -> "/api/tags/"
        Asmr100QueryBuilder.DIR_VAS -> "/api/vas/"
        Asmr100QueryBuilder.DIR_CIRCLES -> "/api/circles/"
        else -> return emptyList()
    }
    val text = this.getApiJson("${Asmr100SitePlugin.API_BASE}$path")
    val array = this.parseJsonArray(text)
    val parsed = when (section) {
        Asmr100QueryBuilder.DIR_TAGS -> Asmr100Parsers.parseTagsDirectory(array)
        Asmr100QueryBuilder.DIR_VAS -> Asmr100Parsers.parseVasDirectory(array)
        Asmr100QueryBuilder.DIR_CIRCLES -> Asmr100Parsers.parseCirclesDirectory(array)
        else -> emptyList()
    }
    if (parsed.isNotEmpty()) {
        directoryCache.put(section, parsed)
    }
    return parsed
}

internal suspend fun Asmr100SitePlugin.loadRelatedWorks(
    currentWorkId: String,
    primaryVa: String?,
    circleName: String?,
): List<MediaItem> {
    val keyword = primaryVa?.let(Asmr100QueryBuilder::sanitizeDslValue)?.let { "\$va:$it\$" }
        ?: circleName?.let(Asmr100QueryBuilder::sanitizeDslValue)?.let { "\$circle:$it\$" }
        ?: return emptyList()
    val body = Asmr100QueryBuilder.searchRequestBody(
        keyword = keyword,
        page = 1,
        order = "dl_count",
        sort = "desc",
        pageSize = Asmr100QueryBuilder.RELATED_PAGE_SIZE,
    ).toString()
    val responseText = suspendRunCatching {
        this.postApiJson("/api/search/", body, allowCache = true)
    }.getOrNull() ?: return emptyList()
    val works = runCatching { this.parseJsonObject(responseText).safeArray("works") }.getOrNull()
        ?: return emptyList()
    return works.mapNotNull { it as? JsonObject }
        .mapNotNull { node ->
            val item = Asmr100Parsers.workItemFromJson(node) ?: return@mapNotNull null
            if (item.id.equals(currentWorkId, ignoreCase = true)) return@mapNotNull null
            node.safeInt("id")?.let { numericId ->
                workNumericIdCache.put(item.id.uppercase(Locale.ROOT), numericId)
            }
            item
        }
        .distinctBy { it.id }
}

internal suspend fun Asmr100SitePlugin.resolveNumericWorkId(workId: String): Int? {
    val normalizedId = workId.uppercase(Locale.ROOT)
    workNumericIdCache.get(normalizedId)?.let { return it }

    // RJ / BJ / VJ 号 → 数字 id：搜索接口对完整作品号精确命中（实测 BJ/VJ 的数字 id 与字面数字不同）。
    val body = Asmr100SitePlugin.searchRequestBody(
        keyword = normalizedId,
        page = 1,
        order = "release",
        sort = "desc",
    ).toString()
    var lastError: SiteException? = null
    var anySuccessful = false
    for (host in Asmr100SitePlugin.API_BASE_CANDIDATES) {
        try {
            val response = http.execute(
                SiteHttpRequest(
                    url = "$host/api/search/",
                    siteId = Asmr100SitePlugin.SITE_ID,
                    method = SiteHttpMethod.POST,
                    kind = SiteRequestKind.API,
                    headers = mapOf("Content-Type" to "application/json"),
                    body = body.encodeToByteArray(),
                    allowCache = true,
                ),
            )
            if (!response.isSuccessful) {
                lastError = this.toSiteException(response)
                if (response.code == 429 && rateLimitBackoffMs > 0L) {
                    delay(this.computeRetryDelayMs(response.retryAfterSeconds))
                }
                continue
            }
            val text = response.bodyText()
            if (!Asmr100SitePlugin.looksLikeJson(text)) {
                lastError = SiteException.ParseError(
                    "音声搜索节点 $host 返回了非 JSON 内容",
                    siteId = Asmr100SitePlugin.SITE_ID,
                )
                continue
            }
            anySuccessful = true
            val root = Json.parseToJsonElement(text).jsonObject
            val works = root.safeArray("works") ?: continue
            val nodes = works.mapNotNull { it as? JsonObject }
            val match = nodes.firstOrNull { node ->
                node.stringOrNull("source_id")?.equals(normalizedId, ignoreCase = true) == true
            }
            match?.safeInt("id")?.let { resolved ->
                workNumericIdCache.put(normalizedId, resolved)
                return resolved
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (se: SiteException) {
            lastError = se
        } catch (io: IOException) {
            lastError = SiteException.Network(
                "音声索引请求失败：${io.message.orEmpty()}",
                siteId = Asmr100SitePlugin.SITE_ID,
                cause = io,
            )
        } catch (error: Exception) {
            lastError = SiteException.ParseError(
                "音声索引解析失败：${error.message.orEmpty()}",
                siteId = Asmr100SitePlugin.SITE_ID,
                cause = error,
            )
        }
    }
    if (!anySuccessful && lastError != null) throw lastError
    return null
}
