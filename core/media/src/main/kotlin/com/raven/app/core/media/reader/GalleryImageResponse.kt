package com.raven.app.core.media.reader

import com.raven.app.core.common.NativeDrainableResponseBody
import com.raven.app.core.common.ResponseLimitExceeded
import com.raven.app.core.common.ResponseStreams
import com.raven.app.core.media.download.DownloadErrorClassifier
import com.raven.app.core.media.reader.GalleryPageRepository.Companion.MAX_GALLERY_IMAGE_BYTES
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import java.io.File
import kotlinx.coroutines.Job
import okhttp3.Response

internal sealed interface GalleryImageResponse {
    data class Image(val bytes: ByteArray) : GalleryImageResponse
    data object InvalidImage : GalleryImageResponse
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
    canDrainToFile: Boolean = false,
    coroutineJob: Job? = null,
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

    val body = response.body
    if (canDrainToFile && body is NativeDrainableResponseBody && body.canDrainDirectly) {
        val tempFile = File.createTempFile("raven-img-", ".tmp")
        return try {
            val lifetime = Job(coroutineJob)
            lifetime.invokeOnCompletion { cause -> if (cause != null) body.cancelNativeDrain() }
            try {
                body.drainToFile(
                    tempFile,
                    maxBytes = MAX_GALLERY_IMAGE_BYTES,
                    expectedBytes = null,
                    computeSha256 = false,
                    allowEmpty = false,
                )
            } finally {
                lifetime.complete()
            }
            val probe = ImageStructureValidator.probeImageFile(tempFile, MAX_GALLERY_IMAGE_BYTES)
            if (probe != null && !probe.valid) {
                GalleryImageResponse.InvalidImage
            } else {
                GalleryImageResponse.Image(tempFile.readBytes())
            }
        } catch (error: ResponseLimitExceeded) {
            GalleryImageResponse.Rejected(
                SiteException.ParseError("单张图片超过 24 MiB 限制", siteId = siteId, cause = error),
                responseHost,
                response.code,
            )
        } finally {
            tempFile.delete()
        }
    }

    return try {
        val bytes = ResponseStreams.read(body.byteStream(), -1L, MAX_GALLERY_IMAGE_BYTES, checkActive)
        GalleryImageResponse.Image(bytes)
    } catch (error: ResponseLimitExceeded) {
        GalleryImageResponse.Rejected(
            SiteException.ParseError("单张图片超过 24 MiB 限制", siteId = siteId, cause = error),
            responseHost,
            response.code,
        )
    }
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
