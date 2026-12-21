package com.raven.app.sites.video

import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.model.CommentItem
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import com.raven.app.sites.video.IwaraPayloadParser.arr
import com.raven.app.sites.video.IwaraPayloadParser.buildImageUrl
import com.raven.app.sites.video.IwaraPayloadParser.num
import com.raven.app.sites.video.IwaraPayloadParser.obj
import com.raven.app.sites.video.IwaraPayloadParser.parseComments
import com.raven.app.sites.video.IwaraPayloadParser.parseImageItem
import com.raven.app.sites.video.IwaraPayloadParser.parseVideoItem
import com.raven.app.sites.video.IwaraPayloadParser.str
import com.raven.app.sites.video.IwaraPayloadParser.thumbnailName
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

internal object IwaraDetailParser {
    private val VIDEO_EXTENSIONS = setOf("mp4", "webm", "mov", "avi", "mkv", "flv", "wmv", "m4v")

    fun buildVideoStreams(metadata: JsonObject, sources: JsonArray, download: Boolean): List<VideoStream> {
        val originalHeight = metadata.obj("file")?.num("height", 0L)?.toInt() ?: 0
        val candidates = sources.mapNotNull { el ->
            val srcObj = el as? JsonObject ?: return@mapNotNull null
            val urls = srcObj.obj("src") ?: return@mapNotNull null
            val downloadUrl = if (download) urls.str("download") else ""
            val raw = downloadUrl.ifBlank { urls.str("view") }.trim()
            val normalized = if (raw.startsWith("//")) "https:$raw" else raw
            if (!UrlSanitizer.isHttpsUrl(normalized)) return@mapNotNull null
            NativeVideoSource(normalized, quality = srcObj.str("name"), isSiteDownload = downloadUrl.isNotBlank())
        }
        candidates.rankedStreams(125, originalHeight)?.let { return it }
        return candidates.mapNotNull { candidate ->
            val normalized = candidate.url
            val name = candidate.quality
            if (name.equals("preview", ignoreCase = true)) return@mapNotNull null
            val isSource = name.equals("Source", ignoreCase = true)
            val height = if (isSource) originalHeight else name.removeSuffix("p").removeSuffix("P").toIntOrNull() ?: return@mapNotNull null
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
                isSiteDownload = candidate.isSiteDownload,
            )
        }.distinctBy { it.label to it.isSiteDownload }.sortedByDescending { stream ->
            val h = VideoSiteSupport.parseStreamHeight(stream.label)
            if (stream.quality == "Source" && h == 0) Int.MAX_VALUE else h
        }
    }

    internal data class Detail(
        val item: MediaItem,
        val description: String,
        val comments: List<CommentItem>,
        val related: List<MediaItem>,
        val pages: List<GalleryPage> = emptyList(),
    )

    internal fun publicDetail(data: JsonObject, related: JsonArray, comments: JsonArray, gallery: Boolean): Detail? =
        RustParsers.request(if (gallery) 189 else 188, {
            // Signed file URLs are consumed by the existing transport only.
            text(JsonObject(data - "fileUrl").toString())
            text(related.toString())
            text(comments.toString())
        }) {
            val item = IwaraPayloadParser.publicItem(this, gallery)
            val pages = if (gallery) List(count(16)) { index ->
                galleryPage(item.url, index + 1, text(), text(), int(), int())
            } else emptyList()
            val description = text()
            val discussion = readIwaraComments()
            val suggestions = buildList {
                while (hasRemaining()) add(IwaraPayloadParser.publicItem(this@request, gallery))
            }
            Detail(item, description, discussion, suggestions, pages)
        }

    fun parseVideoDetail(
        metadata: JsonObject,
        sources: JsonArray,
        related: JsonArray,
        comments: JsonArray,
    ): VideoDetail {
        val detail = publicDetail(metadata, related, comments, gallery = false)
        val item = detail?.item ?: parseVideoItem(metadata)
            ?: throw SiteException.ParseError("Iwara 详情缺少视频信息", siteId = SiteId.IWARA)
        val playbackStreams = buildVideoStreams(metadata, sources, download = false)
        if (playbackStreams.isEmpty()) {
            throw SiteException.ParseError("Iwara 没有可用的 HTTPS 视频源，请稍后重试", siteId = SiteId.IWARA)
        }
        return VideoDetail(
            item = item,
            description = detail?.description ?: metadata.str("body"),
            streams = playbackStreams,
            downloadStreams = buildVideoStreams(metadata, sources, download = true),
            tags = item.tags,
            authors = listOfNotNull(item.author),
            comments = detail?.comments ?: parseComments(comments),
            related = detail?.related ?: parseRelated(related, item.id, ::parseVideoItem),
        )
    }

    fun parseGalleryFiles(data: JsonObject): Pair<List<GalleryPage>, Int> =
        parseGalleryFiles(data, requireGalleryItem(data).url)

    private fun parseGalleryFiles(data: JsonObject, galleryUrl: String): Pair<List<GalleryPage>, Int> {
        var skippedVideos = 0
        val pages = mutableListOf<GalleryPage>()
        for (el in data.arr("files")) {
            val file = el as? JsonObject ?: continue
            val type = file.str("type")
            val mime = file.str("mime")
            val name = file.str("name")
            val ext = name.substringAfterLast('.', "").lowercase()
            val isVideo = type.equals("video", ignoreCase = true) ||
                mime.startsWith("video/", ignoreCase = true) || ext in VIDEO_EXTENSIONS
            if (isVideo) {
                skippedVideos++
                continue
            }
            val fileId = file.str("id")
            if (fileId.isBlank() || name.isBlank()) continue
            pages.add(
                galleryPage(
                    galleryUrl, pages.size + 1, fileId, name,
                    file.num("width", 0L).toInt(), file.num("height", 0L).toInt(),
                ),
            )
        }
        return pages to skippedVideos
    }

    private fun galleryPage(url: String, index: Int, id: String, name: String, width: Int, height: Int): GalleryPage {
        val original = buildImageUrl("original", id, name)
        return GalleryPage(
            index = index, pageUrl = "$url#page=$index", imageUrl = original, originalImageUrl = original,
            thumbUrl = buildImageUrl("thumbnail", id, thumbnailName(name)),
            width = width.takeIf { it > 0 }, height = height.takeIf { it > 0 }, reloadToken = "1",
        )
    }

    fun parseGalleryDetail(data: JsonObject, related: JsonArray, comments: JsonArray): GalleryDetail {
        val detail = publicDetail(data, related, comments, gallery = true)
        val rawItem = detail?.item ?: requireGalleryItem(data)
        val (pages, skippedVideos) = detail?.let { it.pages to 0 } ?: parseGalleryFiles(data, rawItem.url)
        val firstRatio = rawItem.coverAspectRatio ?: pages.firstOrNull()?.let { page ->
            val width = page.width
            val height = page.height
            if (width != null && height != null) width.toFloat() / height.toFloat() else null
        }
        val item = rawItem.copy(pageCount = pages.size, coverAspectRatio = firstRatio)
        val note = if (skippedVideos > 0) "此图集另有 $skippedVideos 个视频文件，未计入图片阅读页数。" else ""
        val description = detail?.description ?: listOf(data.str("body").trim(), note).filter { it.isNotBlank() }.joinToString("\n")
        return GalleryDetail(
            item = item,
            description = description,
            pageCount = pages.size,
            pages = pages,
            tags = item.tags,
            authors = listOfNotNull(item.author),
            comments = detail?.comments ?: parseComments(comments),
            related = detail?.related ?: parseRelated(related, item.id, ::parseImageItem),
            previewPageSize = pages.size,
        )
    }

    private fun requireGalleryItem(data: JsonObject): MediaItem = parseImageItem(data)
        ?: throw SiteException.ParseError("Iwara 图库缺少有效身份", siteId = SiteId.IWARA)

    private inline fun parseRelated(
        data: JsonArray,
        itemId: String,
        parseItem: (JsonObject) -> MediaItem?,
    ): List<MediaItem> = data.mapNotNull { (it as? JsonObject)?.let(parseItem) }
        .filter { it.id != itemId }
        .distinctBy { it.id }
}
