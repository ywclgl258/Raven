@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.feature.player

import android.content.ContentResolver
import android.net.Uri
import androidx.annotation.StringRes
import androidx.media3.datasource.DataSource
import com.raven.app.core.common.UrlSanitizer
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
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class AudioDownloadTrack(val stream: VideoStream, val extension: String, val mimeType: String) {
    val listKey by lazy { StorageRootManager.sha256Hex(stream.url) }

    fun fileName(workTitle: String): String =
        "${GalleryExporter.safeFileBaseName(stream.label.ifBlank { workTitle })}.$extension"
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
        return com.raven.app.core.media.download.file.FileDownloadSpec(
            siteId = siteId,
            mediaId = work.item.id,
            kind = DownloadKind.AUDIO,
            title = work.item.title,
            coverUrl = work.item.coverUrl,
            units = tracks.map { track ->
                com.raven.app.core.media.download.file.FileUnit(
                    key = track.listKey,
                    fileName = track.fileName(work.item.title),
                    url = track.stream.url,
                    headers = track.stream.headers,
                )
            },
        )
    }

    fun cancel() {
        saveJob?.cancel()
    }

    private fun factoryFor(pool: RavenOkHttpPool, url: String): DataSource.Factory {
        downloadFactory?.let { return it }
        val client = pool.clientFor(
            SiteHttpRequest(url = url, siteId = siteId, kind = SiteRequestKind.MEDIA, followRedirects = false),
        ).newBuilder().apply {
            // Cached redirects can rewrite requests before OkHttp enforces its redirect settings.
            interceptors().remove(pool.mediaRedirectCache.interceptor)
            networkInterceptors().remove(pool.mediaRedirectCache.networkInterceptor)
        }.build()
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

internal fun isSiteAudioUrl(url: String, site: SiteDescriptor): Boolean =
    UrlSanitizer.isHttpsUrl(url) && UrlSanitizer.extractHost(url)?.let(site::matchesMediaHost) == true
