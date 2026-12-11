package com.raven.app.sites.audio

import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.model.StreamSubtitle
import kotlinx.serialization.json.JsonObject
import java.util.Locale
import com.raven.app.core.sitespi.stringOrNull

/** The tracks API puts subtitle sidecars and audio encodings in a common folder tree. */
internal class Asmr100TrackSubtitles {
    private data class Sidecar(
        val folder: String,
        val group: String,
        val audioExtension: String?,
        val subtitle: StreamSubtitle,
    )

    private val byStem = mutableMapOf<String, MutableList<Sidecar>>()
    var count = 0
        private set

    fun add(node: JsonObject, title: String, folder: String, group: String): Boolean {
        val format = title.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (format !in formats) return false
        val url = node.stringOrNull("mediaStreamUrl")?.takeIf(UrlSanitizer::isHttpsUrl)
            ?: node.stringOrNull("mediaDownloadUrl")?.takeIf(UrlSanitizer::isHttpsUrl)
            ?: return false
        // Examples include "Track01.mp3.vtt", "Track01.lrc", and "Track01.wav.zh-CN.srt".
        var stem = title.substringBeforeLast('.').trim().lowercase(Locale.ROOT)
        if (stem.substringAfterLast('.', "") in languages) stem = stem.substringBeforeLast('.')
        val audioExtension = stem.substringAfterLast('.', "").takeIf { it in audioExtensions }
        if (audioExtension != null) stem = stem.substringBeforeLast('.')
        if (stem.isBlank()) return false
        byStem.getOrPut(stem) { mutableListOf() } += Sidecar(
            folder, group, audioExtension, StreamSubtitle(url, title, format),
        )
        count++
        return true
    }

    fun forTrack(
        stem: String, folder: String, group: String, extension: String, uniqueGroup: Boolean,
    ): List<StreamSubtitle> {
        val candidates = byStem[stem.lowercase(Locale.ROOT)].orEmpty()
        val inFolder = candidates.filter { it.folder.equals(folder, ignoreCase = true) }
        val inGroup = inFolder.ifEmpty { candidates.filter { it.group.equals(group, ignoreCase = true) } }
        val matches = inGroup.ifEmpty { if (uniqueGroup) candidates else emptyList() }
        return matches.sortedByDescending { it.audioExtension == extension }.map { it.subtitle }.distinctBy { it.url }
    }

    private companion object {
        val formats = setOf("vtt", "lrc", "srt", "ass")
        val audioExtensions = setOf("mp3", "wav", "flac", "m4a", "ogg", "opus", "aac")
        val languages = setOf("zh", "zh-cn", "zh-tw", "zh-hans", "zh-hant", "chs", "cht", "ja", "en")
    }
}
