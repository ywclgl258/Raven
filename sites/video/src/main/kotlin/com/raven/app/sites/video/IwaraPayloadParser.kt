package com.raven.app.sites.video

import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.CommentItem
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.sites.video.IwaraSitePlugin.Companion.BASE_URL
import com.raven.app.sites.video.IwaraSitePlugin.Companion.IMAGE_CDN
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

internal object IwaraPayloadParser {
    const val PAGE_LIMIT: Int = 20
    val idRegex = Regex("[A-Za-z0-9_-]+")
    private val VIDEO_EXTENSIONS: Set<String> = setOf("mp4", "webm", "mov", "avi", "mkv", "flv", "wmv", "m4v")

    fun parseVideoFeed(
        data: JsonElement,
        request: FeedRequest,
        fromCache: Boolean = false,
    ): FeedPage {
        val root = data as? JsonObject
            ?: throw SiteException.ParseError("Iwara 列表响应格式已变化", siteId = SiteId.IWARA)
        val results = root["results"] as? JsonArray
            ?: throw SiteException.ParseError("Iwara 列表响应格式已变化", siteId = SiteId.IWARA)
        val current = (root.num("page", (request.page - 1).toLong()).toInt() + 1).coerceAtLeast(1)
        val limit = root.num("limit", PAGE_LIMIT.toLong()).coerceAtLeast(1L)
        val count = root.num("count", 0L).coerceAtLeast(0L)
        // Dynamic page count recalculation from EVERY response.
        val totalPages = ((count + limit - 1L) / limit).coerceAtMost(Int.MAX_VALUE.toLong()).toInt().coerceAtLeast(current)
        val items = results.mapNotNull { (it as? JsonObject)?.let(::parseVideoItem) }.distinctBy { it.id }
        val hasMore = current < totalPages
        return FeedPage(
            items = items,
            nextPage = if (hasMore) current + 1 else null,
            hasMore = hasMore,
            totalCount = count.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
            totalPages = totalPages,
            title = request.query?.takeIf { it.isNotBlank() },
            fromCache = fromCache,
        )
    }

    fun parseImageFeed(
        data: JsonElement,
        request: FeedRequest,
        fromCache: Boolean = false,
    ): FeedPage {
        val root = data as? JsonObject
            ?: throw SiteException.ParseError("Iwara 图库列表响应格式已变化", siteId = SiteId.IWARA)
        val results = root["results"] as? JsonArray
            ?: throw SiteException.ParseError("Iwara 图库列表响应格式已变化", siteId = SiteId.IWARA)
        val current = (root.num("page", (request.page - 1).toLong()).toInt() + 1).coerceAtLeast(1)
        val limit = root.num("limit", PAGE_LIMIT.toLong()).coerceAtLeast(1L)
        val count = root.num("count", 0L).coerceAtLeast(0L)
        val totalPages = ((count + limit - 1L) / limit).coerceAtMost(Int.MAX_VALUE.toLong()).toInt().coerceAtLeast(current)
        val items = results.mapNotNull { (it as? JsonObject)?.let(::parseImageItem) }.distinctBy { it.id }
        val hasMore = current < totalPages
        return FeedPage(
            items = items,
            nextPage = if (hasMore) current + 1 else null,
            hasMore = hasMore,
            totalCount = count.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
            totalPages = totalPages,
            title = request.query?.takeIf { it.isNotBlank() },
            fromCache = fromCache,
        )
    }

    fun parseVideoItem(obj: JsonObject): MediaItem? {
        val id = obj.str("id")
        val title = HtmlUrlCleaner.cleanText(obj.str("title"))
        if (id.isBlank() || title.isBlank()) return null
        val file = obj.obj("file")
        val fileId = file?.str("id").orEmpty()
        val customThumb = obj.obj("customThumbnail")
        val thumb = when {
            customThumb != null && customThumb.str("id").isNotBlank() && customThumb.str("name").isNotBlank() ->
                buildImageUrl("thumbnail", customThumb.str("id"), customThumb.str("name"))
            fileId.isNotBlank() -> {
                val thumbIndex = obj.num("thumbnail", 0L).toString().padStart(2, '0')
                buildImageUrl("thumbnail", fileId, "thumbnail-$thumbIndex.jpg")
            }
            else -> ""
        }
        val durationSec = file?.num("duration", 0L)?.toInt()?.takeIf { it > 0 }
        val slug = obj.str("slug").takeIf { it.isNotBlank() }
        val canonical = if (slug != null) {
            "$BASE_URL/video/$id/${HtmlUrlCleaner.encodePathSegment(slug)}"
        } else {
            "$BASE_URL/video/$id"
        }
        val tags = parseTagRefs(obj, isGallery = false)
        val author = parseAuthorRef(obj.obj("user"), isGallery = false)
        val isEmbed = obj.str("embedUrl").isNotBlank()
        val dateLabel = VideoSiteSupport.extractDateLabel(obj.str("createdAt"))
        return MediaItem(
            siteId = SiteId.IWARA,
            id = id,
            url = canonical,
            kind = MediaKind.VIDEO,
            title = title,
            coverUrl = thumb,
            durationSeconds = durationSec,
            views = obj.num("numViews", 0L),
            likes = obj.num("numLikes", 0L),
            dateLabel = dateLabel,
            author = author,
            tags = tags,
            previewUrl = if (fileId.isNotBlank()) buildImageUrl("original", fileId, "preview.webp") else null,
            extra = if (isEmbed) mapOf("badge" to "站外视频") else emptyMap(),
        )
    }

    fun parseImageItem(obj: JsonObject): MediaItem? {
        val id = obj.str("id")
        if (id.isBlank() || !idRegex.matches(id)) return null
        val title = HtmlUrlCleaner.cleanText(obj.str("title")).ifBlank { "图库 $id" }
        val thumbnail = obj.obj("thumbnail")
        val thumbId = thumbnail?.str("id").orEmpty()
        val rawName = thumbnail?.str("name").orEmpty()
        val thumbUrl = if (thumbId.isNotBlank() && rawName.isNotBlank()) {
            val posterName = if (rawName.contains('.')) rawName.substringBeforeLast('.') + ".jpg" else "$rawName.jpg"
            buildImageUrl("thumbnail", thumbId, posterName)
        } else {
            ""
        }
        val w = thumbnail?.num("width", 0L)?.toInt() ?: 0
        val h = thumbnail?.num("height", 0L)?.toInt() ?: 0
        val ratio = if (w > 0 && h > 0) w.toFloat() / h.toFloat() else null
        val slug = obj.str("slug").takeIf { it.isNotBlank() }
        val canonical = if (slug != null) {
            "$BASE_URL/image/$id/${HtmlUrlCleaner.encodePathSegment(slug)}"
        } else {
            "$BASE_URL/image/$id"
        }
        return MediaItem(
            siteId = SiteId.IWARA,
            id = id,
            url = canonical,
            kind = MediaKind.PHOTO,
            title = title,
            coverUrl = thumbUrl,
            coverAspectRatio = ratio,
            pageCount = obj.num("numImages", 0L).toInt().takeIf { it > 0 },
            views = obj.num("numViews", 0L),
            likes = obj.num("numLikes", 0L),
            dateLabel = VideoSiteSupport.extractDateLabel(obj.str("createdAt")),
            author = parseAuthorRef(obj.obj("user"), isGallery = true),
            tags = parseTagRefs(obj, isGallery = true),
        )
    }

    fun buildVideoStreams(
        metadata: JsonObject,
        sources: JsonArray,
        download: Boolean,
    ): List<VideoStream> {
        val originalHeight = metadata.obj("file")?.num("height", 0L)?.toInt() ?: 0
        return sources.mapNotNull { el ->
            val srcObj = el as? JsonObject ?: return@mapNotNull null
            val name = srcObj.str("name")
            if (name.equals("preview", ignoreCase = true)) return@mapNotNull null
            val isSource = name.equals("Source", ignoreCase = true)
            val height = if (isSource) originalHeight else name.removeSuffix("p").removeSuffix("P").toIntOrNull() ?: return@mapNotNull null
            val urls = srcObj.obj("src") ?: return@mapNotNull null
            val raw = (if (download) urls.str("download") else urls.str("view")).ifBlank { urls.str("view") }
            val normalized = if (raw.startsWith("//")) "https:$raw" else raw
            if (!UrlSanitizer.isHttpsUrl(normalized)) return@mapNotNull null
            val label = if (isSource) {
                if (height > 0) "${height}p 原画" else "原画"
            } else {
                "${height}p"
            }
            val isHls = normalized.substringBefore('?').endsWith(".m3u8", ignoreCase = true)
            VideoStream(
                quality = if (isSource) "Source" else "${height}p",
                label = label,
                url = normalized,
                isHls = isHls,
                mimeTypeHint = if (isHls) "application/vnd.apple.mpegurl" else "video/mp4",
            )
        }.distinctBy { it.label }.sortedByDescending { stream ->
            val h = VideoSiteSupport.parseStreamHeight(stream.label)
            if (stream.quality == "Source" && h == 0) Int.MAX_VALUE else h
        }
    }

    fun parseVideoDetail(
        metadata: JsonObject,
        sources: JsonArray,
        related: JsonArray = JsonArray(emptyList()),
        comments: JsonArray = JsonArray(emptyList()),
    ): VideoDetail {
        val item = parseVideoItem(metadata)
            ?: throw SiteException.ParseError("Iwara 详情缺少视频信息", siteId = SiteId.IWARA)

        val playbackStreams = buildVideoStreams(metadata, sources, download = false)
        if (playbackStreams.isEmpty()) {
            throw SiteException.ParseError("Iwara 没有可用的 HTTPS 视频源，请稍后重试", siteId = SiteId.IWARA)
        }
        val downloadStreams = buildVideoStreams(metadata, sources, download = true)
        val authors = listOfNotNull(parseAuthorRef(metadata.obj("user"), isGallery = false))
        val parsedRelated = related.mapNotNull { (it as? JsonObject)?.let(::parseVideoItem) }
            .filter { it.id != item.id }
            .distinctBy { it.id }
        val parsedComments = parseComments(comments)

        return VideoDetail(
            item = item,
            description = metadata.str("body"),
            streams = playbackStreams,
            downloadStreams = downloadStreams,
            tags = item.tags,
            authors = authors,
            comments = parsedComments,
            related = parsedRelated,
        )
    }

    private fun parseComments(comments: JsonArray): List<CommentItem> =
        comments.mapIndexedNotNull { idx, el ->
            val c = el as? JsonObject ?: return@mapIndexedNotNull null
            val body = HtmlUrlCleaner.cleanText(c.str("body"))
            if (body.isBlank()) return@mapIndexedNotNull null
            val userObj = c.obj("user")
            val author = userObj?.let { u ->
                u.str("name").ifBlank { u.str("username") }
            }.orEmpty().ifBlank { "用户" }
            CommentItem(
                id = c.str("id").ifBlank { "ic-$idx" },
                author = author,
                body = body,
                timestampLabel = c.str("createdAt").substringBefore('T'),
                avatarUrl = parseAvatarUrl(userObj),
            )
        }

    fun parseGalleryFiles(data: JsonObject): Pair<List<GalleryPage>, Int> {
        val item = parseImageItem(data)
            ?: throw SiteException.ParseError("Iwara 图库缺少有效身份", siteId = SiteId.IWARA)
        var skippedVideos = 0
        val pages = mutableListOf<GalleryPage>()
        for (el in data.arr("files")) {
            val file = el as? JsonObject ?: continue
            val type = file.str("type")
            val mime = file.str("mime")
            val name = file.str("name")
            val ext = name.substringAfterLast('.', "").lowercase()
            val isVideo = type.equals("video", ignoreCase = true) ||
                mime.startsWith("video/", ignoreCase = true) ||
                ext in VIDEO_EXTENSIONS
            if (isVideo) {
                skippedVideos++
                continue
            }
            val fileId = file.str("id")
            if (fileId.isBlank() || name.isBlank()) continue
            val pageNum = pages.size + 1
            val pageUrl = "${item.url}#page=$pageNum"
            val originalUrl = buildImageUrl("original", fileId, name)
            val thumbName = if (name.contains('.')) name.substringBeforeLast('.') + ".jpg" else "$name.jpg"
            val thumbUrl = buildImageUrl("thumbnail", fileId, thumbName)
            val w = file.num("width", 0L).toInt().takeIf { it > 0 }
            val h = file.num("height", 0L).toInt().takeIf { it > 0 }
            pages.add(
                GalleryPage(
                    index = pageNum,
                    pageUrl = pageUrl,
                    imageUrl = originalUrl,
                    originalImageUrl = originalUrl,
                    thumbUrl = thumbUrl,
                    width = w,
                    height = h,
                    reloadToken = "1",
                ),
            )
        }
        return pages to skippedVideos
    }

    fun parseGalleryDetail(
        data: JsonObject,
        related: JsonArray = JsonArray(emptyList()),
        comments: JsonArray = JsonArray(emptyList()),
    ): GalleryDetail {
        val rawItem = parseImageItem(data)
            ?: throw SiteException.ParseError("Iwara 图库缺少有效身份", siteId = SiteId.IWARA)
        val (pages, skippedVideos) = parseGalleryFiles(data)
        val firstRatio = rawItem.coverAspectRatio ?: pages.firstOrNull()?.let { p ->
            val pw = p.width
            val ph = p.height
            if (pw != null && ph != null && pw > 0 && ph > 0) {
                pw.toFloat() / ph.toFloat()
            } else {
                null
            }
        }
        val item = rawItem.copy(
            pageCount = pages.size,
            coverAspectRatio = firstRatio,
        )
        val note = if (skippedVideos > 0) "此图集另有 $skippedVideos 个视频文件，未计入图片阅读页数。" else ""
        val description = listOf(data.str("body").trim(), note).filter { it.isNotBlank() }.joinToString("\n")
        val parsedRelated = related.mapNotNull { (it as? JsonObject)?.let(::parseImageItem) }
            .filter { it.id != item.id }
            .distinctBy { it.id }
        val parsedComments = parseComments(comments)
        return GalleryDetail(
            item = item,
            description = description,
            pageCount = pages.size,
            pages = pages,
            tags = item.tags,
            authors = listOfNotNull(item.author),
            comments = parsedComments,
            related = parsedRelated,
            previewPageSize = pages.size,
        )
    }

    private fun parseAvatarUrl(user: JsonObject?): String {
        val avatar = user?.obj("avatar") ?: return ""
        val avatarId = avatar.str("id")
        val avatarName = avatar.str("name")
        if (avatarId.isBlank() || avatarName.isBlank()) return ""
        return buildImageUrl("avatar", avatarId, avatarName)
    }

    private fun buildImageUrl(size: String, fileId: String, name: String): String =
        "$IMAGE_CDN/image/${HtmlUrlCleaner.encodePathSegment(size)}/${HtmlUrlCleaner.encodePathSegment(fileId)}/${HtmlUrlCleaner.encodePathSegment(name)}"

    private fun parseTagRefs(obj: JsonObject, isGallery: Boolean): List<TagRef> {
        val path = if (isGallery) "images" else "videos"
        return obj.arr("tags").mapNotNull { el ->
            val tagObj = el as? JsonObject ?: return@mapNotNull null
            val tagId = tagObj.str("id").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            TagRef(
                slug = tagId,
                label = tagId,
                url = "$BASE_URL/$path?tags=${HtmlUrlCleaner.encodeQueryParam(tagId)}",
            )
        }
    }

    private fun parseAuthorRef(user: JsonObject?, isGallery: Boolean): AuthorRef? {
        if (user == null) return null
        val id = user.str("id").takeIf { it.isNotBlank() } ?: return null
        val username = user.str("username")
        val name = user.str("name").ifBlank { username }.ifBlank { id }
        val url = if (isGallery) {
            "$BASE_URL/images?user=${HtmlUrlCleaner.encodeQueryParam(id)}"
        } else {
            val seg = if (username.isBlank()) "user" else "profile"
            val key = username.ifBlank { id }
            "$BASE_URL/$seg/${HtmlUrlCleaner.encodePathSegment(key)}"
        }
        return AuthorRef(
            id = id,
            name = name,
            role = "creator",
            url = url,
            avatarUrl = parseAvatarUrl(user),
        )
    }

    fun JsonObject.str(key: String): String =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull.orEmpty()

    private fun JsonObject.num(key: String, fallback: Long): Long =
        (this[key] as? JsonPrimitive)?.longOrNull ?: fallback

    fun JsonObject.bool(key: String): Boolean? =
        (this[key] as? JsonPrimitive)?.booleanOrNull

    fun JsonObject.obj(key: String): JsonObject? =
        this[key] as? JsonObject

    fun JsonObject.arr(key: String): JsonArray =
        (this[key] as? JsonArray) ?: JsonArray(emptyList())
}
