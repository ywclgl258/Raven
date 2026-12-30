package com.raven.app.feature.player

import android.net.Uri
import com.raven.app.core.common.RustParsers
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

/** Pair duplicate titles in the original queue order, before applying any user edits. */
internal fun localAudioReplacements(original: List<VideoStream>, local: List<VideoStream>): Map<VideoStream, VideoStream> {
    if (original.isEmpty() || local.isEmpty()) return emptyMap()
    return checkNotNull(
        RustParsers.request(731, {
            text("AUDIO_LOCAL_REPLACEMENTS")
            int(original.size)
            original.forEach { stream ->
                text(stream.label)
                text(stream.quality)
            }
            int(local.size)
            local.forEach { stream ->
                text(stream.label)
                text(stream.quality)
                text(stream.url)
            }
        }) {
            val pairCount = count(Int.SIZE_BYTES * 2)
            val result = LinkedHashMap<VideoStream, VideoStream>(pairCount)
            repeat(pairCount) {
                val origIndex = int()
                val localIndex = int()
                require(origIndex in original.indices && localIndex in local.indices)
                result[original[origIndex]] = local[localIndex]
            }
            result
        },
    ) { "Rust local audio replacement matching (op 731) unavailable" }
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
