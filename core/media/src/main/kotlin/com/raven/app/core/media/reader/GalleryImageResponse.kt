package com.raven.app.core.media.reader

import com.raven.app.core.media.download.DownloadErrorClassifier
import com.raven.app.core.media.reader.GalleryPageRepository.Companion.MAX_GALLERY_IMAGE_BYTES
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import java.io.ByteArrayOutputStream
import okhttp3.Response

internal sealed interface GalleryImageResponse {
    data class Image(val bytes: ByteArray) : GalleryImageResponse
    data class Rejected(
        val error: SiteException,
        val responseHost: String,
        val status: Int,
        val cooldownMs: Long? = null,
    ) : GalleryImageResponse
}

internal fun readGalleryImageResponse(
    response: Response,
    siteId: SiteId,
    sourceHost: String,
    rejectCrossHost: Boolean,
    checkActive: () -> Unit,
): GalleryImageResponse {
    val responseHost = response.request.url.host
    if (rejectCrossHost && !responseHost.equals(sourceHost, ignoreCase = true)) {
        return GalleryImageResponse.Rejected(
            SiteException.Network("图片发生跨站重定向 ($sourceHost -> $responseHost)", siteId = siteId),
            responseHost,
            response.code,
        )
    }
    if (!response.isSuccessful) {
        val retryAfter = DownloadErrorClassifier.parseRetryAfterMs(response.header("Retry-After"))?.let { it / 1_000L }
        val cooldownMs = when (response.code) {
            429, 503 -> ((retryAfter ?: 4L) * 1_000L).coerceIn(1_500L, 60_000L)
            509 -> 8_000L
            else -> null
        }
        return GalleryImageResponse.Rejected(galleryImageHttpError(response, siteId, retryAfter), responseHost, response.code, cooldownMs)
    }

    val out = ByteArrayOutputStream()
    val buffer = ByteArray(16 * 1024)
    val stream = response.body.byteStream()
    while (true) {
        checkActive()
        val count = stream.read(buffer)
        if (count < 0) break
        if (out.size() + count > MAX_GALLERY_IMAGE_BYTES) {
            return GalleryImageResponse.Rejected(
                SiteException.ParseError("单张图片超过 24 MiB 限制", siteId = siteId),
                responseHost,
                response.code,
            )
        }
        out.write(buffer, 0, count)
    }
    return GalleryImageResponse.Image(out.toByteArray())
}

private fun galleryImageHttpError(response: Response, siteId: SiteId, retryAfter: Long?): SiteException {
    val challenged = response.header("cf-mitigated").equals("challenge", ignoreCase = true)
    return when (response.code) {
        401 -> SiteException.AuthRequired("图片需要登录访问 (HTTP 401)", siteId = siteId)
        403 -> SiteException.Forbidden(
            isChallenge = challenged,
            message = if (challenged) "图片触发站点安全验证 (HTTP 403)" else "图片访问被拒绝 (HTTP 403)",
            siteId = siteId,
        )
        404, 410 -> SiteException.NotFound("图片已被移除 (HTTP ${response.code})", siteId = siteId)
        429, 503 -> if (response.code == 503 && challenged) {
            SiteException.Forbidden(true, "图片触发站点安全验证 (HTTP 503)", siteId = siteId)
        } else {
            SiteException.RateLimited(retryAfter, "图片服务暂时不可用 (HTTP ${response.code})", siteId = siteId)
        }
        509 -> SiteException.QuotaExceeded("原站图片配额已用尽 (HTTP 509)", siteId = siteId)
        else -> SiteException.Network("图片读取失败：HTTP ${response.code}", siteId = siteId)
    }
}
