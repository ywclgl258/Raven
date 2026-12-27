@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.feature.player

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import androidx.annotation.StringRes
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.common.WorkTagSnapshot
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.media.download.file.FileUnit
import com.raven.app.core.media.playback.MediaTransportDataSourceFactory
import com.raven.app.core.media.reader.GalleryExporter
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import com.raven.app.core.network.RavenOkHttpPool
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.SiteRegistry
import java.io.IOException
import java.io.OutputStream
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal data class AudioDownloadTrack(val stream: VideoStream, val extension: String, val mimeType: String) {
    val listKey by lazy { StorageRootManager.sha256Hex(stream.url) }

    fun fileName(workTitle: String): String =
        "${GalleryExporter.safeFileBaseName(stream.label.ifBlank { workTitle })}.$extension"
}

internal fun audioLibraryUnits(tracks: List<AudioDownloadTrack>, workTitle: String): List<FileUnit> {
    val names = tracks.map { it.fileName(workTitle) }
    val counts = names.groupingBy { it.lowercase(Locale.ROOT) }.eachCount()
    return tracks.mapIndexed { index, track ->
        val name = names[index]
        // Even the first ambiguous name may refer to a different track from an older partial download.
        val fileName = if (counts[name.lowercase(Locale.ROOT)] == 1) name else "track-${track.listKey}.${track.extension}"
        FileUnit(
            key = track.listKey,
            fileName = fileName,
            url = track.stream.url,
            headers = track.stream.headers,
            label = track.stream.label,
        )
    }
}

internal sealed interface AudioDownloadStatus {
    data object Idle : AudioDownloadStatus
    data object ChoosingFolder : AudioDownloadStatus
    data class Saving(val percent: Int? = null) : AudioDownloadStatus
    enum class Notice(@StringRes val text: Int) : AudioDownloadStatus {
        Saved(R.string.audio_download_saved),
        Unavailable(R.string.audio_download_source_unavailable),
        Failed(R.string.audio_download_failed),
        Cancelled(R.string.audio_download_cancelled),
        PickerUnavailable(R.string.audio_download_picker_unavailable),
    }

    val isBusy: Boolean get() = this == ChoosingFolder || this is Saving
}

internal class AudioWorkDownloads(
    private val siteId: SiteId,
    private val sites: SiteRegistry,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val currentDetail: () -> VideoDetail?,
) {
    private data class Selection(val workId: String, val track: AudioDownloadTrack)

    private var pending: Selection? = null
    private var saveJob: Job? = null
    private var downloadFactory: DataSource.Factory? = null
    private val statusState = MutableStateFlow<AudioDownloadStatus>(AudioDownloadStatus.Idle)
    val status = statusState.asStateFlow()

    fun options(detail: VideoDetail?): List<AudioDownloadTrack> {
        val site = sites.get(siteId)?.descriptor ?: return emptyList()
        if (detail == null || detail.item.kind != MediaKind.AUDIO || detail.item.siteId != siteId ||
            !site.hasCapability(SiteCapability.NATIVE_AUDIO_DOWNLOADS)
        ) return emptyList()
        return detail.downloadStreams.mapNotNull { audioDownloadTrack(it, site) }.distinctBy { it.stream.url }
    }

    fun chooseFolder(track: AudioDownloadTrack): Boolean {
        if (statusState.value.isBusy) return false
        val detail = currentDetail()
        if (detail == null || track.stream !in detail.downloadStreams) {
            statusState.value = AudioDownloadStatus.Notice.Unavailable
            return false
        }
        pending = Selection(detail.item.id, track)
        statusState.value = AudioDownloadStatus.ChoosingFolder
        return true
    }

    fun pickerUnavailable() {
        pending = null
        statusState.value = AudioDownloadStatus.Notice.PickerUnavailable
    }

    fun onFolderPicked(folder: Uri?, resolver: ContentResolver, pool: RavenOkHttpPool) {
        val selection = pending ?: return
        pending = null
        if (folder == null) {
            statusState.value = AudioDownloadStatus.Notice.Cancelled
            return
        }
        statusState.value = AudioDownloadStatus.Saving()
        saveJob = scope.launch {
            try {
                statusState.value = withContext(io) { save(selection, folder, resolver, pool) }
            } catch (cancelled: CancellationException) {
                statusState.value = AudioDownloadStatus.Notice.Cancelled
                throw cancelled
            } catch (_: ExpiredAudioDownload) {
                statusState.value = AudioDownloadStatus.Notice.Unavailable
            } catch (_: Exception) {
                statusState.value = AudioDownloadStatus.Notice.Failed
            }
        }
    }

    /** Builds a library download spec (one unit per usable track) for the shared offline system. */
    fun librarySpec(detail: VideoDetail?): com.raven.app.core.media.download.file.FileDownloadSpec? {
        val work = detail ?: return null
        val tracks = options(work)
        if (tracks.isEmpty()) return null
        val workTags = WorkTagSnapshot.distinctByIdentity(work.tags + work.characters + work.categories + work.item.tags)
        return com.raven.app.core.media.download.file.FileDownloadSpec(
            siteId = siteId,
            mediaId = work.item.id,
            kind = DownloadKind.AUDIO,
            title = work.item.title,
            coverUrl = work.item.coverUrl,
            url = work.item.url,
            tags = workTags,
            authors = work.authors.ifEmpty { listOfNotNull(work.item.author) },
            description = work.description,
            units = audioLibraryUnits(tracks, work.item.title),
        )
    }

    fun cancel() {
        saveJob?.cancel()
    }

    private fun factoryFor(pool: RavenOkHttpPool, url: String): DataSource.Factory {
        downloadFactory?.let { return it }
        val client = pool.clientFor(
            SiteHttpRequest(url = url, siteId = siteId, kind = SiteRequestKind.MEDIA, followRedirects = false),
        ).copy(
            followRedirects = false,
            followSslRedirects = false,
            mediaRedirectCache = null,
        )
        val factory = MediaTransportDataSourceFactory(client) { sites }.createFactory(siteId = siteId)
        downloadFactory = factory
        return factory
    }

    private suspend fun save(
        selection: Selection,
        folder: Uri,
        resolver: ContentResolver,
        pool: RavenOkHttpPool,
    ): AudioDownloadStatus.Notice {
        val site = sites.get(siteId) ?: return AudioDownloadStatus.Notice.Unavailable
        val detail = currentDetail()?.takeIf { it.item.id == selection.workId }
            ?: return AudioDownloadStatus.Notice.Unavailable
        val track = matchAudioDownload(selection.track, options(detail))
            ?: return AudioDownloadStatus.Notice.Unavailable
        val factory = factoryFor(pool, track.stream.url)
        val fileName = track.fileName(detail.item.title)
        suspend fun transfer(selected: AudioDownloadTrack) {
            saveAudioDocument(factory, site.descriptor, selected, fileName, resolver, folder) { percent ->
                statusState.value = AudioDownloadStatus.Saving(percent)
            }
        }

        try {
            transfer(track)
        } catch (_: ExpiredAudioDownload) {
            val streams = site.videoSource?.refreshDownloadStreams(detail.item.url).orEmpty()
            val refreshed = matchAudioDownload(track, streams.mapNotNull { audioDownloadTrack(it, site.descriptor) })
            if (refreshed == null || currentDetail()?.item?.id != selection.workId) {
                return AudioDownloadStatus.Notice.Unavailable
            }
            transfer(refreshed)
        }
        return AudioDownloadStatus.Notice.Saved
    }
}

private val audioFileExtension = Regex("[a-z0-9]{1,5}")

internal fun audioDownloadTrack(stream: VideoStream, site: SiteDescriptor): AudioDownloadTrack? {
    if (!stream.isSiteDownload || stream.isHls || stream.isPreviewOnly || !isSiteAudioUrl(stream.url, site)) return null
    val mime = stream.mimeTypeHint?.takeIf { it.startsWith("audio/") } ?: return null
    val extension = stream.quality.lowercase(Locale.ROOT).takeIf(audioFileExtension::matches) ?: return null
    return AudioDownloadTrack(stream, extension, mime)
}

internal fun matchAudioDownload(selected: AudioDownloadTrack, options: List<AudioDownloadTrack>): AudioDownloadTrack? {
    val path = UrlSanitizer.parseUriOrNull(selected.stream.url)?.rawPath ?: return null
    val matching = options.filter {
        it.stream.label == selected.stream.label && it.extension == selected.extension && it.mimeType == selected.mimeType
    }
    return matching.firstOrNull { it.stream.url == selected.stream.url }
        ?: matching.distinctBy { it.stream.url }.singleOrNull {
            UrlSanitizer.parseUriOrNull(it.stream.url)?.rawPath == path
        }
}

private fun isSiteAudioUrl(url: String, site: SiteDescriptor): Boolean =
    UrlSanitizer.isHttpsUrl(url) && UrlSanitizer.extractHost(url)?.let(site::matchesMediaHost) == true

private const val BUFFER_SIZE = 64 * 1024
private val staleResponseCodes = setOf(401, 403, 404, 410)
private val redirectResponseCodes = setOf(301, 302, 303, 307, 308)
private val genericDownloadTypes = setOf(
    "application/octet-stream", "binary/octet-stream", "application/ogg",
    "application/force-download", "application/x-download",
)

private class ExpiredAudioDownload : IOException()

private suspend fun saveAudioDocument(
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
