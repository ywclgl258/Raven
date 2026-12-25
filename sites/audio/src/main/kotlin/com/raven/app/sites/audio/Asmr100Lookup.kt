package com.raven.app.sites.audio

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.DirectoryEntry
import com.raven.app.core.model.MediaItem
import com.raven.app.core.sitespi.suspendRunCatching
import kotlinx.serialization.json.JsonObject
import java.util.Locale
import com.raven.app.core.sitespi.safeInt
import com.raven.app.core.sitespi.safeArray

// ---- directory, related works & ID lookup ----

internal suspend fun Asmr100SitePlugin.loadAllDirectoryEntries(section: String): List<DirectoryEntry> {
    val path = when (section) {
        Asmr100QueryBuilder.DIR_TAGS -> "/api/tags/"
        Asmr100QueryBuilder.DIR_VAS -> "/api/vas/"
        Asmr100QueryBuilder.DIR_CIRCLES -> "/api/circles/"
        else -> return emptyList()
    }
    return directoryCache.getOrPutSuspend(section) {
        val parseOp = if (section == Asmr100QueryBuilder.DIR_TAGS) 30 else Asmr100DirectoryParsers.authorOpFor(section)
        if (parseOp != null && RustParsers.available) {
            val piped = suspendRunCatching {
                http.fetchAndParse(
                    request = com.raven.app.core.sitespi.SiteHttpRequest(
                        url = "$preferredApiBase$path",
                        siteId = id,
                        kind = com.raven.app.core.sitespi.SiteRequestKind.API,
                        allowCache = false,
                    ),
                    parseOp = parseOp,
                )
            }.getOrNull()
            val frame = piped?.takeIf { it.isSuccessful }?.parsedFrame
            if (frame != null) {
                val decoded = if (section == Asmr100QueryBuilder.DIR_TAGS) {
                    Asmr100DirectoryParsers.decodeRustTagsFrame(frame)
                } else {
                    Asmr100DirectoryParsers.decodeRustAuthorsFrame(section, frame)
                }
                if (decoded != null) return@getOrPutSuspend decoded
            }
        }
        val text = this.getApiJson("${Asmr100SitePlugin.API_BASE}$path")
        val native = if (section == Asmr100QueryBuilder.DIR_TAGS) {
            Asmr100DirectoryParsers.rustTags(text)
        } else {
            Asmr100DirectoryParsers.rustAuthors(section, text)
        }
        if (native != null) return@getOrPutSuspend native
        val array = this.parseJsonArray(text)
        when (section) {
            Asmr100QueryBuilder.DIR_TAGS -> Asmr100Parsers.parseTagsDirectory(array)
            Asmr100QueryBuilder.DIR_VAS -> Asmr100Parsers.parseVasDirectory(array)
            Asmr100QueryBuilder.DIR_CIRCLES -> Asmr100Parsers.parseCirclesDirectory(array)
            else -> emptyList()
        }
    }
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
    val text = this.postApiJson("/api/search/", body, allowCache = true)
    return RustParsers.request(39, {
        text(normalizedId)
        text(text)
    }, read = asmrResponse { int() })?.value?.also { resolved ->
        workNumericIdCache.put(normalizedId, resolved)
    }
}
