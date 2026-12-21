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
    val source = fetchPostPage(canonical, contentPage = 1)
    val native = rustArticle(source, canonical)
    val firstDoc by lazy(LazyThreadSafetyMode.NONE) {
        if (native == null) source.document() else Document(source.location)
    }
    val firstExtracted = native?.media ?: detailParser.extractImagesWithThumbs(firstDoc)
    val title = native?.title ?: detailParser.extractDetailTitle(firstDoc)
    val coverUrl = native?.coverUrl ?: detailParser.extractDetailCover(firstDoc, firstExtracted.images)
    val extractor = config.embeddedVideoExtractor
    val embeds = native?.embeds
    val embeddedVideos = when {
        extractor == null -> emptyList()
        extractor === cosplayteleVideoExtractor && embeds != null ->
            embeddedVideoItems(embeds, canonical, title, coverUrl)
        // A custom extractor may use elements beyond the native iframe projection.
        else -> extractor(if (native == null) firstDoc else source.document(), canonical, title, coverUrl)
    }.filter { it.kind == MediaKind.VIDEO && it.id.isNotBlank() && it.url.isNotBlank() }
        .distinctBy { it.id }

    if (firstExtracted.images.isEmpty() && embeddedVideos.isEmpty()) {
        RavenLog.w(PHOTO_ENGINE_LOG_TAG, "${descriptor.id.value} gallery contains no readable images url=${LogRedactor.redactUrl(canonical)}")
        throw SiteException.ParseError(
            message = "${descriptor.displayName} 未找到可浏览的图片内容",
            siteId = descriptor.id,
        )
    }

    val linkedPages = native?.pageCount ?: detailParser.extractContentPageCount(firstDoc)
    val indexSizes = if (native == null) config.indexedPageSizes?.invoke(firstDoc, title, firstExtracted.images.size) else native.indexedSizes
    val sizes = indexSizes?.takeIf { index ->
        linkedPages == index.size ||
            (linkedPages == index.size + 1 && loadRequiredPage(canonical, linkedPages).images.isEmpty())
    }
    val contentPageCount = sizes?.size ?: validateContentPageCount(linkedPages, canonical)
    val pages = when {
        sizes != null -> PhotoPageAddress.buildPages(
            sizes, { config.postUrlRule.contentPageUrlBuilder(canonical, it) },
            mapOf(1 to firstExtracted.images), mapOf(1 to firstExtracted.thumbs),
        )
        firstExtracted.images.isEmpty() -> emptyList()
        else -> loadCompleteAlbum(canonical, firstExtracted, contentPageCount)
    }

    val metadata = native?.metadata ?: detailParser.extractDetailMetadata(firstDoc)
    val dateLabel = native?.date ?: detailParser.extractDetailDate(firstDoc, canonical)
    val aspectRatio = if (native != null) native.ratio else detailParser.extractDetailAspectRatio(firstDoc)
    val related = native?.related ?: detailParser.extractDetailRelated(firstDoc, canonical)
    val comments = native?.comments ?: detailParser.extractDetailComments(firstDoc)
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
        extra = buildMap {
            val labels = native?.aiEnhanced?.let { ai ->
                fourKupLabels(ai, pages.size, pages.count { it.originalImageUrl != null })
            } ?: config.detailLabels?.invoke(firstDoc, pages, contentPageCount)
            labels?.let(::putAll)
            if (sizes != null) put("albumBlockSize", sizes.first().toString())
        },
    )
    val description = native?.description?.ifBlank { "共 $totalImages 张" }
        ?: config.metadataSpec.descriptionBuilder?.invoke(firstDoc, totalImages, contentPageCount)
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
    ).also { if (sizes != null) indexes.indexFor(it) }
}

private suspend fun WordPressPhotoEngine.loadCompleteAlbum(
    canonical: String,
    first: ExtractedImages,
    count: Int,
): List<GalleryPage> {
    contentPageCache.put(cacheKey(canonical, 1), first)
    val blocks = mapOf(1 to first) + fetchAlbumPages(count) { loadRequiredPage(canonical, it) }
    val missing = blocks.entries.firstOrNull { it.value.images.isEmpty() }
    if (missing != null) throw SiteException.ParseError(
        "图集未加载完整，${descriptor.displayName} 第 ${missing.key} 分页未找到图片", descriptor.id,
    )
    val pages = PhotoPageAddress.buildPages(
        pageSizes = (1..count).map { blocks.getValue(it).images.size },
        contentPageUrlFor = { config.postUrlRule.contentPageUrlBuilder(canonical, it) },
        resolvedImagesByPage = blocks.mapValues { it.value.images },
        resolvedThumbsByPage = blocks.mapValues { it.value.thumbs },
    )
    val originals = blocks.values.flatMapTo(hashSetOf()) { it.originals }
    return if (originals.isEmpty()) pages else pages.map { page ->
        if (page.imageUrl in originals) page.copy(originalImageUrl = page.imageUrl) else page
    }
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

internal fun WordPressPhotoEngine.validateContentPageCount(doc: Document, canonical: String): Int =
    validateContentPageCount(detailParser.extractContentPageCount(doc), canonical)

private fun WordPressPhotoEngine.validateContentPageCount(claimed: Int, canonical: String): Int {
    if (claimed !in 1..WordPressPhotoEngine.MAX_CONTENT_PAGES) {
        RavenLog.w(PHOTO_ENGINE_LOG_TAG, "${descriptor.id.value} invalid content page count=$claimed url=${LogRedactor.redactUrl(canonical)}")
        throw SiteException.ParseError(
            message = "${descriptor.displayName} 返回的内容分页超出加载范围（$claimed 页），无法完整加载图集",
            siteId = descriptor.id,
        )
    }
    return claimed
}
