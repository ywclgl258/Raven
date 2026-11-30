package com.raven.app.core.media.reader

import com.raven.app.core.media.reader.GalleryPageRepository.Companion.MAX_GALLERY_IMAGE_BYTES
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.network.HostPacer
import com.raven.app.core.network.SiteErrorReporter
import com.raven.app.core.network.SiteHttpErrorMapper
import com.raven.app.core.network.SiteRequestTag
import com.raven.app.core.network.recordSiteFailure
import com.raven.app.core.sitespi.GallerySource
import com.raven.app.core.sitespi.ImageUnscrambler
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.SiteRegistry
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/** Bounded image transport with gallery URL recovery and optional strip reconstruction. */
internal class GalleryImageFetcher(
    private val imageClient: OkHttpClient,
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
        val resolvedPage = if (!hintPageUrl.isNullOrBlank()) {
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
    ): Pair<GalleryPage, ByteArray> {
        val (currentPage, rawBytes) = fetchRawImageBytesWithReload(
            siteId = siteId,
            initialPage = initialPage,
            gallerySource = gallerySource,
            preferOriginal = preferOriginal,
            refererHint = refererHint,
        )

        val finalBytes = if (unscrambler.needsUnscramble(currentPage, imageUnscrambler)) {
            unscrambler.unscrambleToBytes(rawBytes, currentPage, imageUnscrambler)
        } else {
            rawBytes
        }

        check(ImageStructureValidator.isValidImageBytes(finalBytes, MAX_GALLERY_IMAGE_BYTES, requireAndroidImageDecoder)) {
            "图源未返回可识别的完整图片，请重试此页"
        }
        return currentPage to finalBytes
    }

    suspend fun fetchRawImageBytesWithReload(
        siteId: SiteId,
        initialPage: GalleryPage,
        gallerySource: GallerySource,
        preferOriginal: Boolean,
        refererHint: String?,
    ): Pair<GalleryPage, ByteArray> {
        var currentPage = initialPage
        suspend fun fetchAndValidate(page: GalleryPage): ByteArray {
            val bytes = fetchImageBytes(siteId, page, gallerySource, preferOriginal, refererHint)
            if (!ImageStructureValidator.isValidImageBytes(bytes, MAX_GALLERY_IMAGE_BYTES, requireAndroidImageDecoder)) {
                throw SiteException.Network("图源未返回可识别的完整图片，正在尝试备用线路", siteId = siteId)
            }
            return bytes
        }

        val rawBytes = try {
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
        return currentPage to rawBytes
    }

    private suspend fun fetchImageBytes(
        siteId: SiteId,
        page: GalleryPage,
        gallerySource: GallerySource,
        preferOriginal: Boolean,
        refererHint: String?,
    ): ByteArray {
        val targetUrl = if (preferOriginal && !page.originalImageUrl.isNullOrBlank()) {
            page.originalImageUrl!!
        } else {
            page.imageUrl
        }
        val parsedTarget = targetUrl.toHttpUrlOrNull()
            ?: throw SiteException.Network("无效的图片地址：$targetUrl", siteId = siteId)
        val referer = refererHint?.takeIf { it.isNotBlank() }
            ?: page.pageUrl.substringBefore('#').takeIf { it.startsWith("http", ignoreCase = true) }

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
                    ),
                ),
            )
        if (!referer.isNullOrBlank()) {
            reqBuilder.header("Referer", referer)
        }

        val plugin = siteRegistryProvider().get(siteId)
        hostPacer?.paceForImageWithJitter(parsedTarget.host, plugin?.descriptor)

        val response = try {
            executeCancellable(imageClient.newCall(reqBuilder.build()))
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Throwable) {
            val error = SiteHttpErrorMapper.fromThrowable(e, siteId)
            if (plugin != null) errorReporter?.recordSiteFailure(plugin, error, parsedTarget.host)
            throw error
        }

        val ctx = currentCoroutineContext()
        return response.use { res ->
            fun report(error: SiteException): SiteException {
                if (plugin != null) {
                    errorReporter?.recordSiteFailure(plugin, error, parsedTarget.host, res.request.url.host, res.code)
                }
                return error
            }

            if (gallerySource.rejectCrossHostImageRedirect &&
                !res.request.url.host.equals(parsedTarget.host, ignoreCase = true)
            ) {
                throw report(
                    SiteException.Network(
                        message = "图片发生跨站重定向 (${parsedTarget.host} -> ${res.request.url.host})",
                        siteId = siteId,
                    ),
                )
            }
            if (!res.isSuccessful) {
                val retryAfter = com.raven.app.core.media.download.DownloadErrorClassifier
                    .parseRetryAfterMs(res.header("Retry-After"))
                    ?.let { it / 1_000L }
                when (res.code) {
                    429, 503 -> {
                        val cooldownMs = ((retryAfter ?: 4L) * 1_000L).coerceIn(1_500L, 60_000L)
                        hostPacer?.penalize(parsedTarget.host, cooldownMs)
                    }
                    509 -> hostPacer?.penalize(parsedTarget.host, 8_000L)
                }
                val error = when (res.code) {
                    401 -> SiteException.AuthRequired("图片需要登录访问 (HTTP 401)", siteId = siteId)
                    403 -> {
                        val challenged = res.header("cf-mitigated")?.equals("challenge", ignoreCase = true) == true
                        SiteException.Forbidden(
                            isChallenge = challenged,
                            message = if (challenged) "图片触发站点安全验证 (HTTP 403)" else "图片访问被拒绝 (HTTP 403)",
                            siteId = siteId,
                        )
                    }
                    404, 410 -> SiteException.NotFound("图片已被移除 (HTTP ${res.code})", siteId = siteId)
                    429 -> SiteException.RateLimited(
                        retryAfterSeconds = retryAfter,
                        message = "图片服务暂时不可用 (HTTP ${res.code})",
                        siteId = siteId,
                    )
                    503 -> {
                        val challenged = res.header("cf-mitigated")?.equals("challenge", ignoreCase = true) == true
                        if (challenged) {
                            SiteException.Forbidden(
                                isChallenge = true,
                                message = "图片触发站点安全验证 (HTTP 503)",
                                siteId = siteId,
                            )
                        } else {
                            SiteException.RateLimited(
                                retryAfterSeconds = retryAfter,
                                message = "图片服务暂时不可用 (HTTP ${res.code})",
                                siteId = siteId,
                            )
                        }
                    }
                    509 -> SiteException.QuotaExceeded("原站图片配额已用尽 (HTTP 509)", siteId = siteId)
                    else -> SiteException.Network("图片读取失败：HTTP ${res.code}", siteId = siteId)
                }
                throw report(error)
            }
            val body = res.body ?: throw report(SiteException.Network("图片响应为空", siteId = siteId))
            val rawBytes = body.byteStream().use { stream ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                while (true) {
                    ctx.ensureActive()
                    val count = stream.read(buf)
                    if (count < 0) break
                    if (out.size() + count > MAX_GALLERY_IMAGE_BYTES) {
                        throw report(SiteException.ParseError("单张图片超过 24 MiB 限制", siteId = siteId))
                    }
                    out.write(buf, 0, count)
                }
                out.toByteArray()
            }
            val transportHook = plugin?.mediaTransportHook
            if (transportHook != null && transportHook.requiresFullResponseUnwrap(targetUrl)) {
                transportHook.unwrapMediaBytes(targetUrl, rawBytes)?.bytes ?: rawBytes
            } else {
                rawBytes
            }
        }
    }
}
