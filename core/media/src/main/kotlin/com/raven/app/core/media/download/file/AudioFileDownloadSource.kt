@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.download.file

import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.media.download.DownloadErrorClassifier
import com.raven.app.core.media.playback.MediaTransportDataSourceFactory
import com.raven.app.core.media.playback.RustMediaDataSource
import com.raven.app.core.media.reader.GalleryStorageException
import com.raven.app.core.media.storage.AtomicFiles
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.network.AudioFileTransfer
import com.raven.app.core.network.RavenHttpCall
import com.raven.app.core.network.drainAudioFile
import java.io.File
import java.io.IOException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** The playback router still owns site headers, signed origins, DNS and unwrapping. */
class AudioFileDownloadSource(
    private val transport: MediaTransportDataSourceFactory,
) : FileDownloadSource {
    override fun supports(kind: DownloadKind): Boolean = kind == DownloadKind.AUDIO

    override suspend fun fetch(siteId: SiteId, unit: FileUnit, target: File): Boolean {
        val spec = DataSpec.Builder().setUri(unit.url).setKey(unit.url).build()
        val source = transport.routedSource(siteId, unit.headers).resolve(spec)
        if (source is RustMediaDataSource && source.allowsFileResume && !transport.usesSignedOrigins(siteId)) {
            return downloadAudio(siteId, unit, target) { source.downloadCall(spec, it) }
        }
        return writeTransformed(source, spec, unit, target)
    }

    private suspend fun writeTransformed(source: DataSource, spec: DataSpec, unit: FileUnit, target: File): Boolean {
        val ctx = currentCoroutineContext()
        val lifetime = Job(ctx[Job])
        lifetime.invokeOnCompletion { if (it != null) closeSource(source) }
        try {
            ctx.ensureActive()
            source.open(spec)
            AtomicFiles.replace(target) { temp ->
                temp.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        ctx.ensureActive()
                        val read = source.read(buffer, 0, buffer.size)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                    }
                }
                ctx.ensureActive()
                validateAudio(temp, unit.expectedBytes)
            }
            return true
        } finally {
            lifetime.complete()
            closeSource(source)
        }
    }

    private fun closeSource(source: DataSource) {
        try {
            source.close()
        } catch (error: IOException) {
            RavenLog.w("FileDownload", "Audio source close failed", error)
        }
    }
}

private fun validateAudio(file: File, expected: Long?) {
    val size = file.length()
    if (size <= 0L || expected != null && expected != size) throw IOException("音频长度不符")
}

internal suspend fun downloadAudio(
    siteId: SiteId,
    unit: FileUnit,
    target: File,
    open: (Long) -> RavenHttpCall,
): Boolean {
    val ctx = currentCoroutineContext()
    val key = StorageRootManager.sha256Hex(target.name)
    val temp = File(target.parentFile, ".raven-$key.part")
    val marker = File(target.parentFile, temp.name + ".resume.part")
    var offset = checkNotNull(RustParsers.request(851, {
        text(temp.absolutePath)
        text(unit.url)
        long(unit.expectedBytes ?: -1L)
    }) { long().also { require(it >= 0L) } }) { "音频断点读取失败" }
    while (true) {
        ctx.ensureActive()
        val call = open(offset)
        val lifetime = Job(ctx[Job])
        lifetime.invokeOnCompletion { if (it != null) call.cancel() }
        val outcome = try {
            call.execute().use { response ->
                ctx.ensureActive()
                val status = response.code
                when {
                    response.header("cf-mitigated").equals("challenge", true) ->
                        throw SiteException.Forbidden(true, "音频站点需要验证", siteId)
                    status == 401 || status == 403 -> throw SiteException.AuthRequired("音频访问未授权", siteId)
                    status == 404 || status == 410 -> throw SiteException.NotFound("音频已被移除", siteId)
                    status == 509 -> throw SiteException.QuotaExceeded("音频流量配额已用尽", siteId)
                    status == 429 || status == 503 -> {
                        val retry = DownloadErrorClassifier.parseRetryAfterMs(response.header("Retry-After"))
                        throw SiteException.RateLimited(retry?.let { (it + 999) / 1_000 }, "音频服务暂时不可用", siteId)
                    }
                    status in 500..504 -> throw SiteException.Network("音频服务器错误 ($status)", siteId)
                }
                response.drainAudioFile(temp, unit.url, unit.expectedBytes, offset)
            }
        } catch (error: IOException) {
            ctx.ensureActive()
            if (error is SocketException || error is SocketTimeoutException || error is UnknownHostException) {
                throw SiteException.Network("音频连接中断", siteId, error)
            }
            throw error
        } finally {
            lifetime.complete()
        }
        ctx.ensureActive()
        when (outcome) {
            AudioFileTransfer.COMPLETE -> {
                validateAudio(temp, unit.expectedBytes)
                AtomicFiles.publish(temp, target)
                if (marker.exists() && !marker.delete()) RavenLog.w("FileDownload", "Cannot clear audio checkpoint")
                return true
            }
            AudioFileTransfer.RESTART -> {
                check(offset > 0L) { "音频断点无法重建" }
                offset = 0L
            }
            AudioFileTransfer.INVALID -> throw SiteException.ParseError("音频响应长度或范围不符", siteId)
            AudioFileTransfer.STORAGE -> throw GalleryStorageException("音频写入失败，请检查存储空间")
            AudioFileTransfer.NETWORK -> throw SiteException.Network("音频流中断", siteId)
        }
    }
}
