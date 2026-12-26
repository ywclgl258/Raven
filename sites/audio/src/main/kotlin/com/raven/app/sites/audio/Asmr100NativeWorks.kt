package com.raven.app.sites.audio

import com.raven.app.core.common.RustContract
import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.safeArray
import com.raven.app.core.sitespi.SitePageParser
import kotlinx.serialization.json.JsonObject

// Keep a valid absent result distinct from a frame rejected by RustParsers.decode.
internal class Asmr100Response<T>(val value: T?)

internal fun <T : Any> asmrResponse(read: RustParsers.Frame.() -> T): RustParsers.Frame.() -> Asmr100Response<T> = {
    if (flag()) {
        Asmr100Response(read())
    } else {
        require(!hasRemaining())
        check(!RustContract.legacyViolation()) { "ASMR response has no native result" }
        Asmr100Response<T>(null)
    }
}

internal fun worksParser(page: Int, request: FeedRequest) = SitePageParser(33, large = true) {
    val filters = request.advancedFilters
    int(page)
    int(Asmr100Constants.PAGE_SIZE)
    int(filters.minDurationMinutes ?: 0)
    int(filters.maxDurationMinutes ?: 0)
    int(filters.minRating ?: 0)
}

/**
 * The caller handles malformed envelopes and pages beyond the packet budget.
 * Validate personal pagination before publishing any cache changes.
 */
internal fun Asmr100SitePlugin.nativeWorks(
    json: String, request: FeedRequest, page: Int, seed: Int?, unfiltered: Boolean,
    personal: JsonObject? = null,
    frame: ByteArray? = null,
): FeedPage? {
    val decoded = worksParser(page, request).decode(json, frame, read = asmrResponse {
        val total = int()
        val pages = int().also { require(it >= page) }
        val cache = mutableListOf<Pair<String, Int>>()
        val items = buildList<MediaItem> {
            while (hasRemaining()) {
                val numeric = int()
                val id = text()
                cache.add(id to numeric)
                if (flag()) add(readWork(id, numeric))
            }
        }
        val next = (page + 1).takeIf { page < pages }
        FeedPage(
            items = items, nextPage = next, hasMore = next != null, totalPages = pages,
            nextCursor = if (seed != null && next != null) "$seed:$next" else null,
            totalCount = total.takeIf { it > 0 },
            title = if (personal != null) null else Asmr100SitePlugin.feedTitle(request), fromCache = false,
        ) to cache
    })?.value
    if (decoded == null) return null
    val (result, ids) = decoded
    val returned = if (personal == null) ids.size else ids.map { it.first }.distinct().size
    validateWorkPage(page, returned, unfiltered, result.totalCount, personal)
    ids.forEach { (id, numeric) -> workNumericIdCache.put(id.uppercase(), numeric) }
    return result
}

internal fun validateWorkPage(page: Int, returned: Int, unfiltered: Boolean, total: Int?, personal: JsonObject?) {
    if (personal != null) {
        personal.hasNextAccountPage(page, returned)
        if (returned == 0 && !personal.safeArray("works").isNullOrEmpty()) {
            throw SiteException.ParseError("听单内容格式异常", siteId = Asmr100SitePlugin.SITE_ID)
        }
    }
    if (unfiltered && returned == 0 && total == null) {
        throw SiteException.ParseError("音声列表为空且无分页信息，API 可能已改版", siteId = Asmr100SitePlugin.SITE_ID)
    }
}

private fun RustParsers.Frame.readTags(): List<TagRef> = List(count(16)) {
    TagRef(text(), text(), "tag", "${Asmr100Constants.BASE_URL}/works?keyword=${text()}", int().takeIf { it >= 0 })
}

private fun RustParsers.Frame.readWork(id: String, numeric: Int, imageType: String = "240x240"): MediaItem {
    val base = Asmr100Constants.BASE_URL
    val title = text()
    val language = text().ifBlank { null }
    val circle = text().ifBlank { null }
    val cover = if (flag()) text() else "${Asmr100Constants.API_BASE}/api/cover/$numeric.jpg?type=$imageType"
    val release = text().ifBlank { null }
    val duration = int().takeIf { it > 0 }
    val rating = Float.fromBits(int()).takeIf { it > 0 && it <= 5 }
    val views = if (flag()) long() else null
    val likes = long().takeIf { it > 0 }
    val extra = buildMap<String, String> {
        put(Asmr100WorkParsers.EXTRA_API_ID, numeric.toString())
        repeat(int().also { require(it in 0..7) }) { put(text(), text()) }
    }
    val tags = readTags()
    return MediaItem(
        siteId = Asmr100QueryBuilder.SITE_ID, id = id, url = "$base/work/$id", kind = MediaKind.AUDIO,
        title = title, coverUrl = cover, durationSeconds = duration, rating = rating, views = views,
        likes = likes, dateLabel = release, tags = tags, language = language, extra = extra,
        author = circle?.let { AuthorRef(it, it, "社团", Asmr100QueryBuilder.directoryWorkUrl("\$circle:$it\$")) },
    )
}

internal data class Asmr100NativeDetail(
    val item: MediaItem,
    val authors: List<AuthorRef>,
    val tags: List<TagRef>,
    val categories: List<TagRef>,
    val editions: List<MediaItem>,
    private val descriptionParts: List<String>,
) {
    fun description(summary: Asmr100TrackSummary): String? = RustParsers.request(45, {
        descriptionParts.forEach { text(it) }
        int(item.durationSeconds ?: summary.totalDurationSeconds.coerceAtLeast(0))
        int(summary.streams.size)
        int(summary.subtitleCount)
        int(summary.scriptCount)
        int(summary.imageCount)
    }) { text() }
}

internal fun workDetailParser(workId: String) = SitePageParser(44) { text(workId) }

internal fun nativeWorkDetail(json: String, currentWorkId: String, frame: ByteArray? = null): Asmr100NativeDetail? =
    workDetailParser(currentWorkId).decode(json, frame, read = asmrResponse {
        val base = Asmr100Constants.BASE_URL
        val numeric = int()
        val id = text()
        val authors = List(count(4)) {
            val name = text()
            AuthorRef(name, name, "CV", Asmr100QueryBuilder.directoryWorkUrl("\$va:$name\$"))
        }
        val categories = List(count(12)) {
            val slug = text()
            val label = text()
            val namespace = text()
            val url = if (slug == Asmr100Constants.SECTION_SUBTITLED) "$base/works?subtitle=1"
                else Asmr100QueryBuilder.directoryWorkUrl(slug)
            TagRef(slug, label, namespace, url)
        }
        val item = readWork(id, numeric, imageType = "main")
        val tags = readTags()
        val editions = List(count(16)) {
            val apiId = int()
            val workId = text()
            MediaItem(
                siteId = Asmr100QueryBuilder.SITE_ID, id = workId, url = "$base/work/$workId",
                kind = MediaKind.AUDIO, title = text(), language = text().ifBlank { null },
                coverUrl = "${Asmr100Constants.API_BASE}/api/cover/$apiId.jpg?type=240x240",
                author = item.author?.let { AuthorRef(it.id, it.name, "社团") },
                extra = mapOf(Asmr100WorkParsers.EXTRA_API_ID to apiId.toString()),
            )
        }
        Asmr100NativeDetail(item, authors, tags, categories, editions, List(5) { text() })
    })?.value
