package com.raven.app.sites.video

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.CommentItem
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.positionalCommentId
import com.raven.app.sites.video.IwaraSitePlugin.Companion.BASE_URL
import com.raven.app.sites.video.IwaraSitePlugin.Companion.IMAGE_CDN
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

internal object IwaraPayloadParser {
    val idRegex = Regex("[A-Za-z0-9_-]+")
    private val uuidRegex = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F-]{27,}")
    private val dateParamRegex = Regex("^(\\d{4})(?:-(\\d{1,2}))?$")
    private val mainScriptRegex = Regex("""src=["'](/main\.[a-fA-F0-9]+\.js)["']""")
    private val saltRegex = Regex(""""_"\+[\w$.]+expires\+"_([A-Za-z0-9]{16,})"""")
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    fun parseJson(body: String): JsonElement = json.parseToJsonElement(body)

    fun isUserId(value: String): Boolean = uuidRegex.matches(value.trim())

    fun parseDateFilterParam(raw: String?): Pair<Int?, Int?> {
        val match = raw?.trim()?.let { dateParamRegex.matchEntire(it) } ?: return null to null
        val year = match.groupValues[1].toIntOrNull()?.takeIf { it in 1900..2200 } ?: return null to null
        val month = match.groupValues[2].takeIf { it.isNotEmpty() }?.toIntOrNull()?.takeIf { it in 1..12 }
        return year to month
    }

    fun extractMainScriptPath(html: String): String? = mainScriptRegex.find(html)?.groupValues?.get(1)

    fun extractSaltFromScript(script: String): String? = saltRegex.find(script)?.groupValues?.get(1)

    fun publicItem(frame: RustParsers.Frame, gallery: Boolean): MediaItem = with(frame) {
        val id = text()
        val title = text()
        val slug = text()
        val thumbId = text()
        val thumbName = text()
        val file = text()
        val date = text()
        val creatorId = text()
        val username = text()
        val creatorName = text()
        val avatarId = text()
        val avatarName = text()
        val size = int().takeIf { it > 0 }
        val ratio = Float.fromBits(int()).takeIf { it > 0f }
        val embed = flag()
        val views = long()
        val likes = long()
        val path = if (gallery) "images" else "videos"
        val tags = buildList {
            repeat(int()) {
                val tag = text()
                add(TagRef(slug = tag, label = tag, url = "$BASE_URL/$path?tags=${HtmlUrlCleaner.encodeQueryParam(tag)}"))
            }
        }
        val avatar = if (avatarId.isBlank() || avatarName.isBlank()) "" else buildImageUrl("avatar", avatarId, avatarName)
        MediaItem(
            siteId = SiteId.IWARA, id = id, title = title,
            url = canonicalUrl(if (gallery) "image" else "video", id, slug),
            kind = if (gallery) MediaKind.PHOTO else MediaKind.VIDEO,
            coverUrl = if (thumbId.isBlank() || thumbName.isBlank()) "" else buildImageUrl("thumbnail", thumbId, thumbName),
            coverAspectRatio = ratio, pageCount = size.takeIf { gallery }, durationSeconds = size.takeUnless { gallery },
            views = views, likes = likes, dateLabel = VideoSiteSupport.extractDateLabel(date),
            author = creatorId.takeIf { it.isNotBlank() }?.let { creator(it, username, creatorName, avatar, gallery) },
            tags = tags,
            previewUrl = if (file.isBlank()) null else buildImageUrl("original", file, "preview.webp"),
            extra = buildMap {
                if (embed) put("badge", "站外视频")
                if (embed || file.isNotBlank()) put("filter.来源", if (embed) "站外视频" else "站内视频")
            },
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
        val tags = parseTagRefs(obj, isGallery = false)
        val author = parseAuthorRef(obj.obj("user"), isGallery = false)
        val isEmbed = obj.str("embedUrl").isNotBlank()
        val dateLabel = VideoSiteSupport.extractDateLabel(obj.str("createdAt"))
        return MediaItem(
            siteId = SiteId.IWARA,
            id = id,
            url = canonicalUrl("video", id, obj.str("slug")),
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
            extra = buildMap {
                if (isEmbed) put("badge", "站外视频")
                if (isEmbed || fileId.isNotBlank()) put("filter.来源", if (isEmbed) "站外视频" else "站内视频")
            },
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
            buildImageUrl("thumbnail", thumbId, thumbnailName(rawName))
        } else {
            ""
        }
        val w = thumbnail?.num("width", 0L)?.toInt() ?: 0
        val h = thumbnail?.num("height", 0L)?.toInt() ?: 0
        val ratio = if (w > 0 && h > 0) w.toFloat() / h.toFloat() else null
        return MediaItem(
            siteId = SiteId.IWARA,
            id = id,
            url = canonicalUrl("image", id, obj.str("slug")),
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

    fun parseComments(comments: JsonArray, start: Int = 0, skip: Int = 0): List<CommentItem> =
        comments.mapIndexedNotNull { idx, el ->
            if (idx < skip) return@mapIndexedNotNull null
            val c = el as? JsonObject ?: return@mapIndexedNotNull null
            val body = HtmlUrlCleaner.cleanText(c.str("body"))
            if (body.isBlank()) return@mapIndexedNotNull null
            val userObj = c.obj("user")
            val author = userObj?.let { u ->
                u.str("name").ifBlank { u.str("username") }
            }.orEmpty().ifBlank { "用户" }
            CommentItem(
                id = c.str("id").ifBlank { positionalCommentId(start + idx) },
                author = author,
                body = body,
                timestampLabel = c.str("createdAt").substringBefore('T'),
                avatarUrl = parseAvatarUrl(userObj),
            )
        }

    private fun canonicalUrl(path: String, id: String, slug: String): String {
        val base = "$BASE_URL/$path/$id"
        return if (slug.isBlank()) base else "$base/${HtmlUrlCleaner.encodePathSegment(slug)}"
    }

    private fun parseAvatarUrl(user: JsonObject?): String {
        val avatar = user?.obj("avatar") ?: return ""
        val avatarId = avatar.str("id")
        val avatarName = avatar.str("name")
        if (avatarId.isBlank() || avatarName.isBlank()) return ""
        return buildImageUrl("avatar", avatarId, avatarName)
    }

    fun thumbnailName(name: String): String = name.substringBeforeLast('.') + ".jpg"

    fun buildImageUrl(size: String, fileId: String, name: String): String =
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
        return creator(id, user.str("username"), user.str("name"), parseAvatarUrl(user), isGallery)
    }

    private fun creator(id: String, username: String, rawName: String, avatar: String, isGallery: Boolean): AuthorRef {
        val name = rawName.ifBlank { username }.ifBlank { id }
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
            avatarUrl = avatar,
        )
    }

    fun JsonObject.str(key: String): String =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull.orEmpty()

    fun JsonObject.num(key: String, fallback: Long): Long =
        (this[key] as? JsonPrimitive)?.longOrNull ?: fallback

    fun JsonObject.bool(key: String): Boolean? =
        (this[key] as? JsonPrimitive)?.booleanOrNull

    fun JsonObject.obj(key: String): JsonObject? =
        this[key] as? JsonObject

    fun JsonObject.arr(key: String): JsonArray =
        (this[key] as? JsonArray) ?: JsonArray(emptyList())
}
