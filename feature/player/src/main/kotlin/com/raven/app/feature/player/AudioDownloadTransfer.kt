@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.feature.player

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.SiteDescriptor
import java.io.IOException
import java.io.OutputStream
import java.util.Locale
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private const val BUFFER_SIZE = 64 * 1024
private val staleResponseCodes = setOf(401, 403, 404, 410)
private val redirectResponseCodes = setOf(301, 302, 303, 307, 308)
private val genericDownloadTypes = setOf(
    "application/octet-stream", "binary/octet-stream", "application/ogg",
    "application/force-download", "application/x-download",
)

internal class ExpiredAudioDownload : IOException()

internal suspend fun saveAudioDocument(
    factory: DataSource.Factory,
    site: SiteDescriptor,
    track: AudioDownloadTrack,
    fileName: String,
    resolver: ContentResolver,
    folder: Uri,
    onProgress: (Int) -> Unit,
) {
    val coroutine = currentCoroutineContext()
    var destination: Uri? = null
    try {
        runInterruptible {
            val source = factory.createDataSource()
            try {
                val length = openAudioFile(source, track.stream.url, site)
                coroutine.ensureActive()
                val parent = DocumentsContract.buildDocumentUriUsingTree(folder, DocumentsContract.getTreeDocumentId(folder))
                val created = DocumentsContract.createDocument(resolver, parent, track.mimeType, fileName)
                    ?: throw IOException("Audio destination could not be created")
                destination = created
                resolver.openOutputStream(created, "wt")?.use { output ->
                    copyAudioBytes(length, source::read, output, coroutine::ensureActive, onProgress)
                } ?: throw IOException("Audio destination could not be opened")
            } finally {
                source.close()
            }
        }
    } catch (error: Throwable) {
        destination?.let { incomplete ->
            withContext(NonCancellable) {
                if (!runCatching { DocumentsContract.deleteDocument(resolver, incomplete) }.getOrDefault(false)) {
                    RavenLog.w("AudioDownload", "Could not remove incomplete audio document")
                }
            }
        }
        throw error
    }
}

private fun openAudioFile(source: DataSource, url: String, site: SiteDescriptor): Long {
    if (!isSiteAudioUrl(url, site)) throw IOException("Invalid audio file origin")
    val length = openAudioUrl(source, url)
    val headers = source.responseHeaders
    val contentType = headerValue(headers, "Content-Type")
    val finalUrl = source.uri?.toString()
    if (length == 0L || finalUrl == null || !isSiteAudioUrl(finalUrl, site) || !isAudioFileResponse(contentType) ||
        headers.keys.any { it.equals("Content-Range", ignoreCase = true) }
    ) throw IOException("Invalid audio file response")
    return length
}

private fun openAudioUrl(source: DataSource, url: String): Long {
    var target = url.toHttpUrlOrNull() ?: throw IOException("Invalid audio file URL")
    repeat(6) {
        try {
            return source.open(DataSpec.Builder().setUri(target.toString()).build())
        } catch (error: HttpDataSource.InvalidResponseCodeException) {
            if (error.responseCode in staleResponseCodes) throw ExpiredAudioDownload()
            if (error.responseCode !in redirectResponseCodes) throw error
            val location = headerValue(error.headerFields, "Location")
            target = resolveAudioRedirect(target, location) ?: throw IOException("Invalid audio redirect")
            source.close()
        }
    }
    throw IOException("Too many audio redirects")
}

internal fun resolveAudioRedirect(origin: HttpUrl, location: String?): HttpUrl? = location?.let(origin::resolve)
    ?.takeIf {
        it.scheme == origin.scheme && it.host == origin.host && it.port == origin.port &&
            it.username.isEmpty() && it.password.isEmpty()
    }

private fun headerValue(fields: Map<String, List<String>>, name: String): String? =
    fields.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value?.firstOrNull()

internal fun isAudioFileResponse(contentType: String?): Boolean {
    val mime = contentType?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT).orEmpty()
    if (mime.endsWith("mpegurl")) return false
    return mime.isBlank() || mime.startsWith("audio/") || mime in genericDownloadTypes
}

internal fun copyAudioBytes(
    totalBytes: Long,
    read: (ByteArray, Int, Int) -> Int,
    output: OutputStream,
    ensureActive: () -> Unit,
    onProgress: (Int) -> Unit,
) {
    val buffer = ByteArray(BUFFER_SIZE)
    var written = 0L
    var lastPercent = 0
    if (totalBytes > 0L) onProgress(lastPercent)
    while (true) {
        ensureActive()
        val size = read(buffer, 0, buffer.size)
        if (size == C.RESULT_END_OF_INPUT) break
        ensureActive()
        output.write(buffer, 0, size)
        written += size
        if (totalBytes > 0L) {
            val percent = (100.0 * written / totalBytes).toInt().coerceAtMost(100)
            if (percent != lastPercent) {
                lastPercent = percent
                onProgress(percent)
            }
        }
    }
    ensureActive()
    if (written == 0L || (totalBytes != C.LENGTH_UNSET.toLong() && written != totalBytes)) {
        throw IOException("Incomplete audio file")
    }
}
