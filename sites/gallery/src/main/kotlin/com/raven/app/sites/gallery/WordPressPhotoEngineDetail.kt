package com.raven.app.sites.gallery

import com.raven.app.core.common.log.LogRedactor
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.jsoup.nodes.Document

/** Gallery detail loading and content-page validation for [WordPressPhotoEngine]. */

internal suspend fun WordPressPhotoEngine.loadDetail(url: String): GalleryDetail {
    val canonical = canonicalizePostUrl(url) ?: run {
        RavenLog.w(PHOTO_ENGINE_LOG_TAG, "${descriptor.id.value} unrecognized gallery URL=${LogRedactor.redactUrl(url)}")
        throw SiteException.ParseError("无法识别 ${descriptor.displayName} 图集地址", descriptor.id)
    }
    val firstDoc = this.fetchPostDocument(canonical, contentPage = 1)
    val firstExtracted = detailParser.extractImagesWithThumbs(firstDoc)
    val title = detailParser.extractDetailTitle(firstDoc)
    val coverUrl = detailParser.extractDetailCover(firstDoc, firstExtracted.images)
    val embeddedVideos = config.embeddedVideoExtractor
        ?.invoke(firstDoc, canonical, title, coverUrl)
        .orEmpty()
        .filter { it.kind == MediaKind.VIDEO && it.id.isNotBlank() && it.url.isNotBlank() }
        .distinctBy { it.id }

    if (firstExtracted.images.isEmpty() && embeddedVideos.isEmpty()) {
        RavenLog.w(PHOTO_ENGINE_LOG_TAG, "${descriptor.id.value} gallery contains no readable images url=${LogRedactor.redactUrl(canonical)}")
        throw SiteException.ParseError(
            message = "${descriptor.displayName} 未找到可浏览的图片内容",
            siteId = descriptor.id,
        )
    }

    val contentPageCount = this.validateContentPageCount(firstDoc, canonical)
    val pages: List<GalleryPage>
    if (firstExtracted.images.isNotEmpty()) {
        contentPageCache.put(this.cacheKey(canonical, 1), firstExtracted)
        // Capacity is the *validated* count, never the raw site claim (bounded by MAX_CONTENT_PAGES).
        val imagesByPage = LinkedHashMap<Int, List<String>>(contentPageCount)
        val thumbsByPage = LinkedHashMap<Int, List<String?>>(contentPageCount)
        val sizes = ArrayList<Int>(contentPageCount)
        val fetchedExtras = if (contentPageCount > 1) {
            fetchAlbumPages(contentPageCount) { loadRequiredPage(canonical, it) }
        } else {
            emptyMap()
        }
        for (contentPage in 1..contentPageCount) {
            val extracted = if (contentPage == 1) {
                firstExtracted
            } else {
                fetchedExtras.getValue(contentPage)
            }
            if (extracted.images.isEmpty()) {
                RavenLog.w(PHOTO_ENGINE_LOG_TAG, "${descriptor.id.value} content page $contentPage empty url=${LogRedactor.redactUrl(canonical)}")
                throw SiteException.ParseError(
                    message = "图集未加载完整，${descriptor.displayName} 第 $contentPage 分页未找到图片",
                    siteId = descriptor.id,
                )
            }
            imagesByPage[contentPage] = extracted.images
            thumbsByPage[contentPage] = extracted.thumbs
            sizes += extracted.images.size
        }
        pages = PhotoPageAddress.buildPages(
            pageSizes = sizes,
            contentPageUrlFor = { page -> config.postUrlRule.contentPageUrlBuilder(canonical, page) },
            resolvedImagesByPage = imagesByPage,
            resolvedThumbsByPage = thumbsByPage,
        ).let { flat ->
            val originals = (fetchedExtras.values + firstExtracted).flatMapTo(hashSetOf()) { it.originals }
            if (originals.isEmpty()) flat else flat.map { page ->
                if (page.imageUrl in originals) page.copy(originalImageUrl = page.imageUrl) else page
            }
        }
    } else {
        pages = emptyList()
    }

    val metadata = detailParser.extractDetailMetadata(firstDoc)
    val dateLabel = detailParser.extractDetailDate(firstDoc, canonical)
    val aspectRatio = detailParser.extractDetailAspectRatio(firstDoc)
    val related = detailParser.extractDetailRelated(firstDoc, canonical)
    val comments = detailParser.extractDetailComments(firstDoc)
    val postId = extractPostId(canonical) ?: run {
        RavenLog.w(PHOTO_ENGINE_LOG_TAG, "${descriptor.id.value} unable to derive post ID url=${LogRedactor.redactUrl(canonical)}")
        throw SiteException.ParseError("无法解析 ${descriptor.displayName} 作品编号", descriptor.id)
    }
    val totalImages = pages.size
    val item = MediaItem(
        siteId = descriptor.id,
        id = postId,
        url = canonical,
        kind = descriptor.primaryKind,
        title = title,
        coverUrl = coverUrl,
        coverAspectRatio = aspectRatio,
        pageCount = totalImages,
        dateLabel = dateLabel.ifBlank { null },
        author = metadata.authors.firstOrNull(),
        tags = metadata.tags,
        extra = config.detailLabels?.invoke(firstDoc, pages, contentPageCount).orEmpty(),
    )
    val description = config.metadataSpec.descriptionBuilder?.invoke(firstDoc, totalImages, contentPageCount)
        ?: detailParser.defaultDescription(totalImages, contentPageCount)

    return GalleryDetail(
        item = item,
        description = description,
        pageCount = totalImages,
        pages = pages,
        tags = metadata.tags,
        authors = metadata.authors,
        characters = metadata.characters,
        categories = metadata.categories,
        comments = comments,
        related = related,
        embeddedVideos = embeddedVideos,
        previewPageSize = firstExtracted.images.size.takeIf { it > 0 },
        fileSizeLabel = metadata.fileSizeLabel,
    )
}

private suspend fun WordPressPhotoEngine.loadRequiredPage(canonical: String, page: Int): ExtractedImages {
    suspend fun readPage() = try {
        loadAndCacheContentPage(canonical, page, forceReload = false)
    } catch (error: SiteException.NotFound) {
        throw SiteException.ParseError("图集未加载完整，第 $page 页不存在，请重试", descriptor.id)
    }

    return try {
        readPage()
    } catch (error: SiteException.Network) {
        val cause = error.cause
        val timeout = cause is SocketTimeoutException || (cause is InterruptedIOException && cause.message == "timeout")
        if (!timeout) throw error
        currentCoroutineContext().ensureActive()
        readPage()
    }
}

internal fun WordPressPhotoEngine.validateContentPageCount(doc: Document, canonical: String): Int {
    val claimed = detailParser.extractContentPageCount(doc)
    if (claimed !in 1..WordPressPhotoEngine.MAX_CONTENT_PAGES) {
        RavenLog.w(PHOTO_ENGINE_LOG_TAG, "${descriptor.id.value} invalid content page count=$claimed url=${LogRedactor.redactUrl(canonical)}")
        throw SiteException.ParseError(
            message = "${descriptor.displayName} 返回的内容分页超出加载范围（$claimed 页），无法完整加载图集",
            siteId = descriptor.id,
        )
    }
    return claimed
}
