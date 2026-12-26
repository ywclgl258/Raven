package com.raven.app.sites.audio

import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.model.StreamSubtitle
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.SitePageParser
import com.raven.app.core.sitespi.stringOrNull

internal data class Asmr100Tracks(val summary: Asmr100TrackSummary, val imageOnly: Boolean)

private val trackParser = SitePageParser(46)

internal suspend fun Asmr100SitePlugin.loadTracks(numericId: Int): Asmr100Tracks {
    val (json, frame) = getApiPage("${Asmr100SitePlugin.API_BASE}/api/tracks/$numericId?v=2", trackParser)
    nativeTrackTree(json, frame)?.let { return it }
    val nodes = parseJsonNodes(json)
    val summary = Asmr100Parsers.parseTrackTree(nodes)
    return Asmr100Tracks(summary, summary.imageCount > 0 && nodes.all { it.stringOrNull("type") == "image" })
}

internal fun nativeTrackTree(json: String, frame: ByteArray? = null): Asmr100Tracks? = trackParser.decode(json, frame, read = asmrResponse {
    val imageOnly = flag()
    val subtitleCount = int().also { require(it >= 0) }
    val scriptCount = int().also { require(it >= 0) }
    val imageCount = int().also { require(it >= 0) }
    val seconds = int().also { require(it >= 0) }
    val streams = readTracks()
    val downloads = readTracks()
    require(!imageOnly || (imageCount > 0 && streams.isEmpty() && downloads.isEmpty()))
    Asmr100Tracks(
        Asmr100TrackSummary(streams, downloads, subtitleCount, scriptCount, imageCount, seconds),
        imageOnly,
    )
})?.value

private fun RustParsers.Frame.readTracks(): List<VideoStream> = List(count(28)) {
    val quality = text()
    val label = text()
    val url = text()
    val mime = text().ifEmpty { null }
    val siteDownload = flag()
    require(UrlSanitizer.isSafeHttpUrl(url, allowHttp = !siteDownload))
    val bandwidth = if (flag()) long() else null
    val subtitles = List(count(12)) {
        val source = text().also { require(UrlSanitizer.isHttpsUrl(it)) }
        StreamSubtitle(source, text(), text())
    }
    VideoStream(
        quality = quality, label = label, url = url, mimeTypeHint = mime, bandwidthBps = bandwidth,
        subtitles = subtitles, isSiteDownload = siteDownload,
    )
}
