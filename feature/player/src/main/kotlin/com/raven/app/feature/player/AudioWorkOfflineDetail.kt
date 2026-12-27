package com.raven.app.feature.player

import android.net.Uri
import com.raven.app.core.media.download.OfflineMediaHandle
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import java.io.File

/** Converts downloaded audio files into local streams, keeping persisted track titles when present. */
internal fun offlineAudioStreams(
    handle: OfflineMediaHandle.OfflineAudio,
    fileUri: (File) -> String = { Uri.fromFile(it).toString() },
): List<VideoStream> {
    val units = handle.manifest?.units.orEmpty()
    val labelsByFile = units
        .filter { it.label.isNotBlank() }
        .associate { it.fileName to it.label }
    val files = handle.files.map(::File).associateBy { it.name }
    val ordered = units.mapNotNull { files[it.fileName] }.distinct().ifEmpty { files.values.toList() }
    return ordered.map { file ->
        VideoStream(
            quality = file.extension.lowercase().ifBlank { "audio" },
            label = labelsByFile[file.name]?.takeIf(String::isNotBlank) ?: file.nameWithoutExtension,
            url = fileUri(file),
        )
    }
}

/** Online labels may carry duration, subtitle and encoding details absent from the local title. */
private fun VideoStream.audioTrackIdentity(): Pair<String?, String> {
    val entry = parseAudioTrackEntry(0, label, quality)
    val suffix = entry.title.substringAfterLast(" (", "")
    val title = if (suffix.endsWith(')') && ':' in suffix && suffix.dropLast(1).all { it.isDigit() || it == ':' }) {
        entry.title.substringBeforeLast(" (")
    } else entry.title
    val name = title.removeSuffix(" [字幕]")
    val stem = if (name.substringAfterLast('.', "").equals(quality, ignoreCase = true)) {
        name.substringBeforeLast('.')
    } else name
    return entry.folder to stem
}

/** Pair duplicate titles in the original queue order, before applying any user edits. */
internal fun localAudioReplacements(original: List<VideoStream>, local: List<VideoStream>): Map<VideoStream, VideoStream> {
    val byLabel = local.groupBy { it.label }
    val byTitle = local.groupBy { it.audioTrackIdentity() }
    return original.groupBy { it.audioTrackIdentity() }.flatMap { (key, tracks) ->
        val candidates = byTitle[key].orEmpty()
        val exact = tracks.mapNotNull { track -> byLabel[track.label]?.singleOrNull()?.let { track to it } }
        when {
            exact.size == tracks.size && exact.distinctBy { it.second.url }.size == tracks.size -> exact
            candidates.size == tracks.size -> tracks.zip(candidates)
            else -> emptyList()
        }
    }.toMap()
}

/** Builds the offline audio work detail from the download manifest and local track files. */
internal fun buildOfflineAudioDetail(
    route: RavenRoute.AudioWork,
    siteId: SiteId,
    handle: OfflineMediaHandle.OfflineAudio,
    fileUri: (File) -> String = { Uri.fromFile(it).toString() },
): VideoDetail {
    val manifest = handle.manifest
    val tags = manifest?.tags.orEmpty()
    val authors = manifest?.authors.orEmpty()
    val item = MediaItem(
        siteId = siteId,
        id = route.mediaId,
        url = manifest?.url?.takeIf(String::isNotBlank) ?: route.url,
        kind = MediaKind.AUDIO,
        title = manifest?.title?.takeIf(String::isNotBlank) ?: route.title.ifBlank { route.mediaId },
        coverUrl = manifest?.coverUrl?.takeIf(String::isNotBlank) ?: route.coverUrl,
        author = authors.firstOrNull(),
        tags = tags,
    )
    return VideoDetail(
        item = item,
        description = manifest?.description.orEmpty(),
        streams = offlineAudioStreams(handle, fileUri),
        tags = tags,
        authors = authors,
    )
}
