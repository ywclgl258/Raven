package com.raven.app.core.media.reader

import com.raven.app.core.media.reader.GalleryPageRepository.Companion.MAX_GALLERY_IMAGE_BYTES
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.CbcImageTransportHook
import com.raven.app.core.network.HostPacer
import com.raven.app.core.network.NoImageRedirects
import com.raven.app.core.network.RavenHttpClient
import com.raven.app.core.network.SiteErrorReporter
import com.raven.app.core.network.SiteHttpErrorMapper
import com.raven.app.core.network.SiteRequestTag
import com.raven.app.core.network.executePublicCall
import com.raven.app.core.network.forPublicImageRead
import com.raven.app.core.network.imageRefererForTarget
import com.raven.app.core.network.recordSiteFailure
import com.raven.app.core.sitespi.GallerySource
import com.raven.app.core.sitespi.ImageUnscrambler
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteOriginalImage
import com.raven.app.core.sitespi.SiteOriginalImageSource
import com.raven.app.core.sitespi.SitePacingPolicy
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.SiteRegistry
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request

/** Bounded image transport with gallery URL recovery and optional strip reconstruction. */
internal class GalleryImageFetcher(
    private val imageClient: RavenHttpClient,
    private val siteRegistryProvider: () -> SiteRegistry,
    private val unscrambler: JmcomicBitmapUnscrambler,
    private val requireAndroidImageDecoder: Boolean,
    private val hostPacer: HostPacer?,
    private val errorReporter: SiteErrorReporter?,
) {
    suspend fun resolveOnlineGalleryPage(
        detail: GalleryDetail,
        pageIndex: Int,
        hintPageUrl: String?,
        gallerySource: GallerySource,
        preferOriginal: Boolean,
        forceReload: Boolean,
        previousPage: GalleryPage? = null,
    ): GalleryPage {
        // Restored albums need the detail's block sizes to validate a page before caching it.
        val indexed = detail.item.extra["albumBlockSize"]?.toIntOrNull()?.let { it in 1 until detail.pageCount } == true
        val resolvedPage = if (!indexed && !hintPageUrl.isNullOrBlank()) {
            val reloadUrl = if (forceReload && previousPage != null) {
                gallerySource.reloadUrlOnError(SiteException.Network("用户手动重试", siteId = detail.item.siteId), previousPage)
                    ?: hintPageUrl
            } else {
                hintPageUrl
            }
            gallerySource.resolvePageImage(reloadUrl, preferOriginal = preferOriginal, forceReload = forceReload)
        } else {
            val page = gallerySource.loadGalleryPage(detail, pageIndex, forceReload = forceReload)
            if (page.imageUrl.isBlank()) {
                gallerySource.resolvePageImage(page.pageUrl, preferOriginal = preferOriginal, forceReload = forceReload)
            } else {
                page
            }
        }
        check(resolvedPage.index == pageIndex) { "原站返回了错误的图页编号（期望 $pageIndex，实际 ${resolvedPage.index}）" }
        return resolvedPage
    }

    suspend fun fetchAndUnscrambleWithReload(
        siteId: SiteId,
        initialPage: GalleryPage,
        gallerySource: GallerySource,
        imageUnscrambler: ImageUnscrambler,
        preferOriginal: Boolean,
        refererHint: String?,
        requireOriginal: Boolean = false,
    ): Pair<GalleryPage, ByteArray> {
        val (page, result) = fetchWithReload(
            siteId, initialPage, gallerySource, preferOriginal, refererHint, requireOriginal, imageUnscrambler,
        )
        return page to (result as GalleryImageResponse.Image).bytes
    }

    suspend fun fetchRawImageBytesWithReload(
        siteId: SiteId,
        initialPage: GalleryPage,
        gallerySource: GallerySource,
        preferOriginal: Boolean,
        refererHint: String?,
        requireOriginal: Boolean = false,
    ): Pair<GalleryPage, ByteArray> {
        val (page, result) = fetchWithReload(siteId, initialPage, gallerySource, preferOriginal, refererHint, requireOriginal)
        return page to (result as GalleryImageResponse.Image).bytes
    }

    suspend fun fetchWithReload(
        siteId: SiteId,
        initialPage: GalleryPage,
        gallerySource: GallerySource,
        preferOriginal: Boolean,
        refererHint: String?,
        requireOriginal: Boolean,
        imageUnscrambler: ImageUnscrambler? = null,
        stagedFile: File? = null,
    ): Pair<GalleryPage, GalleryImageResponse.Payload> {
        var currentPage = initialPage
        val originalSource = if (requireOriginal) gallerySource.originalImageSource else null
        suspend fun fetchAndValidate(page: GalleryPage): GalleryImageResponse.Payload {
            if (requireOriginal && page.originalImageUrl.isNullOrBlank()) {
                throw SiteException.NotFound("原站没有提供第 ${page.index} 页的原图", siteId = siteId)
            }
            try {
                // A refreshed URL can also change the strip plan. Never publish a scrambled source directly.
                val target = stagedFile?.takeIf {
                    imageUnscrambler != null && !unscrambler.needsUnscramble(page, imageUnscrambler)
                }
                val result = fetchImage(
                    siteId, page, gallerySource, preferOriginal || requireOriginal, refererHint, originalSource, target,
                )
                val valid = when (result) {
                    is GalleryImageResponse.Image -> ImageStructureValidator.isValidImageBytes(
                        result.bytes, MAX_GALLERY_IMAGE_BYTES, requireAndroidImageDecoder,
                    )
                    is GalleryImageResponse.Staged -> ImageStructureValidator.validateImageFile(
                        result.file, MAX_GALLERY_IMAGE_BYTES, requireAndroidImageDecoder, result.length, inspected = null,
                    )
                }
                if (!valid) {
                    if (originalSource != null) {
                        throw SiteException.ParseError("原站未返回可识别的完整原图", siteId = siteId)
                    }
                    throw SiteException.Network("图源未返回可识别的完整图片，正在尝试备用线路", siteId = siteId)
                }
                return result
            } catch (cause: SiteException) {
                if (originalSource == null || cause is SiteException.Cancelled) throw cause
                throw OriginalImageDownloadFailure(cause)
            } catch (cause: IOException) {
                if (originalSource == null || cause is GalleryStorageException) throw cause
                throw OriginalImageDownloadFailure(SiteHttpErrorMapper.fromThrowable(cause, siteId))
            }
        }

        val raw = try {
            fetchAndValidate(currentPage)
        } catch (ce: CancellationException) {
            throw ce
        } catch (cause: SiteException) {
            if (cause is SiteException.RateLimited) throw cause
            val reloadUrl = gallerySource.reloadUrlOnError(cause, currentPage)
                ?.takeIf { it.isNotBlank() }
                ?: throw cause
            currentPage = gallerySource.resolvePageImage(reloadUrl, preferOriginal = preferOriginal, forceReload = true)
            check(currentPage.index == initialPage.index) { "刷新图源返回了错误的图页编号" }
            fetchAndValidate(currentPage)
        }
        if (raw is GalleryImageResponse.Image && imageUnscrambler != null &&
            unscrambler.needsUnscramble(currentPage, imageUnscrambler)
        ) {
            val bytes = unscrambler.unscrambleToBytes(raw.bytes, currentPage, imageUnscrambler)
            check(ImageStructureValidator.isValidImageBytes(bytes, MAX_GALLERY_IMAGE_BYTES, requireAndroidImageDecoder)) {
                "图源未返回可识别的完整图片，请重试此页"
            }
            return currentPage to GalleryImageResponse.Image(bytes)
        }
        return currentPage to raw
    }

    private suspend fun fetchImage(
        siteId: SiteId,
        page: GalleryPage,
        gallerySource: GallerySource,
        preferOriginal: Boolean,
        refererHint: String?,
        originalSource: SiteOriginalImageSource?,
        stagedFile: File?,
    ): GalleryImageResponse.Payload {
        val original = originalSource?.fetchOriginalImage(page, MAX_GALLERY_IMAGE_BYTES)
        val targetUrl = when (original) {
            is SiteOriginalImage.Bytes -> return GalleryImageResponse.Image(original.bytes)
            is SiteOriginalImage.Location -> original.url
            null -> page.originalImageUrl?.takeIf { preferOriginal && it.isNotBlank() } ?: page.imageUrl
        }
        val originalLocation = original is SiteOriginalImage.Location
        val parsedTarget = targetUrl.toHttpUrlOrNull()
            ?: throw SiteException.Network("无效的图片地址", siteId = siteId)
        if (originalLocation && (!parsedTarget.isHttps || parsedTarget.port != 443 ||
                parsedTarget.username.isNotEmpty() || parsedTarget.password.isNotEmpty() || parsedTarget.fragment != null)
        ) {
            throw SiteException.ParseError("无效的原图跳转地址", siteId = siteId)
        }
        val referer = if (originalLocation) page.pageUrl else refererHint?.takeIf { it.isNotBlank() } ?: page.pageUrl

        val reqBuilder = Request.Builder()
            .url(parsedTarget)
            .tag(
                SiteRequestTag::class.java,
                SiteRequestTag(
                    siteId = siteId,
                    siteRequest = SiteHttpRequest(
                        url = targetUrl,
                        siteId = siteId,
                        kind = SiteRequestKind.IMAGE,
                        followRedirects = !originalLocation,
                        allowCookies = false,
                        sessionScope = if (originalLocation) RequestSessionScope.ISOLATED else RequestSessionScope.SITE,
                    ),
                ),
            )
        if (originalLocation) {
            reqBuilder.tag(NoImageRedirects::class.java, NoImageRedirects)
        }
        imageRefererForTarget(referer, parsedTarget)?.let { reqBuilder.header("Referer", it) }

        val plugin = siteRegistryProvider().get(siteId)
        hostPacer?.paceForImageWithJitter(
            parsedTarget.host,
            plugin?.descriptor,
            plugin?.pacingPolicy ?: SitePacingPolicy.Default,
        )

        val ctx = currentCoroutineContext()
        val unwrapHook = plugin?.mediaTransportHook?.takeIf { it.requiresFullResponseUnwrap(targetUrl) }
        val request = reqBuilder.build().forPublicImageRead(MAX_GALLERY_IMAGE_BYTES.toInt())
        val result = executePublicCall(imageClient, request) { call ->
            call.consumeResponse(mapRequestFailure = { failure ->
                val error = SiteHttpErrorMapper.fromThrowable(failure, siteId)
                if (plugin != null) errorReporter?.recordSiteFailure(plugin, error, parsedTarget.host)
                error
            }) { response ->
                if (originalLocation && response.request.url != parsedTarget) {
                    throw SiteException.Network("原图地址发生了额外跳转", siteId = siteId)
                }
                readGalleryImageResponse(
                    response = response,
                    siteId = siteId,
                    sourceHost = parsedTarget.host,
                    rejectCrossHost = gallerySource.rejectCrossHostImageRedirect,
                    canDrainToFile = unwrapHook == null,
                    imageKey = { (unwrapHook as? CbcImageTransportHook)?.imageDrainKey(targetUrl) },
                    stagedFile = stagedFile,
                    coroutineJob = ctx[Job],
                ) {
                    ctx.ensureActive()
                }
            }
        }
        val rawBytes = when (result) {
            is GalleryImageResponse.Staged -> return result
            is GalleryImageResponse.Image -> result.bytes
            GalleryImageResponse.InvalidImage -> ByteArray(0)
            is GalleryImageResponse.Rejected -> {
                result.cooldownMs?.let { hostPacer?.penalize(parsedTarget.host, it) }
                if (plugin != null) {
                    errorReporter?.recordSiteFailure(plugin, result.error, parsedTarget.host, result.responseHost, result.status)
                }
                throw result.error
            }
        }

        return GalleryImageResponse.Image(unwrapHook?.unwrapMediaBytes(targetUrl, rawBytes)?.bytes ?: rawBytes)
    }
}

internal class OriginalImageDownloadFailure(val siteError: SiteException) : Exception(siteError.message, siteError)
