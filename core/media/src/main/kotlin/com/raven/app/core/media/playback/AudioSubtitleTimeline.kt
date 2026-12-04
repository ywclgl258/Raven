@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.playback

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.extractor.text.DefaultSubtitleParserFactory
import androidx.media3.extractor.text.SubtitleParser
import androidx.media3.extractor.text.CuesWithTiming
import com.raven.app.core.common.log.RavenLog
import java.util.TreeMap
import kotlinx.coroutines.CancellationException

private const val MAX_CUE_GROUPS = 25_000
internal const val MAX_SUBTITLE_BYTES = 2 * 1024 * 1024

internal val subtitleMimeTypes = mapOf(
    "vtt" to MimeTypes.TEXT_VTT,
    "srt" to MimeTypes.APPLICATION_SUBRIP,
    "ass" to MimeTypes.TEXT_SSA,
    "ssa" to MimeTypes.TEXT_SSA,
)

/** The returned lookup accepts the current position in milliseconds, including backwards seeks. */
fun parseAudioSubtitle(format: String, document: String): (Long) -> String {
    val text = document.removePrefix("\uFEFF")
    if (format == "lrc") return parseLrc(text)
    val mime = requireNotNull(subtitleMimeTypes[format]) { "Unsupported subtitle format" }
    val subtitle = parseSubtitleDocument("", mime, text.toByteArray(Charsets.UTF_8))
    return { positionMs -> subtitle.cuesAt(positionMs, 0).mapNotNull { it.text }.joinToString("\n") }
}

internal fun parseSubtitleDocument(label: String, mime: String, bytes: ByteArray): PlayerExternalSubtitle {
    val parser = DefaultSubtitleParserFactory().create(Format.Builder().setSampleMimeType(mime).build())
    val cueGroups = ArrayList<CuesWithTiming>()
    try {
        parser.parse(bytes, SubtitleParser.OutputOptions.allCues()) { group ->
            if (group.startTimeUs != C.TIME_UNSET && group.endTimeUs > group.startTimeUs && group.cues.isNotEmpty()) {
                if (cueGroups.size >= MAX_CUE_GROUPS) throw UnsupportedSubtitleException()
                cueGroups.add(group)
            }
        }
    } catch (ce: CancellationException) {
        throw ce
    } catch (_: IllegalArgumentException) {
        throw UnsupportedSubtitleException()
    } catch (error: RuntimeException) {
        RavenLog.w("PlayerSubtitle", "Could not parse subtitle cues", error)
        throw UnsupportedSubtitleException()
    }
    if (cueGroups.isEmpty()) throw UnsupportedSubtitleException()
    return PlayerExternalSubtitle(label.take(160), cueGroups)
}

private val lrcTime = Regex("""\[(\d{1,6}):([0-5]\d)(?:[.:](\d{1,3}))?\]""")
private val lrcOffset = Regex("""(?im)^\s*\[offset:\s*([+-]?\d{1,9})\s*\]""")

private fun parseLrc(text: String): (Long) -> String {
    val offset = lrcOffset.find(text)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
    val lines = TreeMap<Long, MutableList<String>>()
    var cueCount = 0
    for (line in text.lineSequence()) {
        val trimmed = line.trimStart()
        val starts = mutableListOf<Long>()
        var cursor = 0
        while (true) {
            val match = lrcTime.matchAt(trimmed, cursor) ?: break
            val (minutes, seconds, fraction) = match.destructured
            require(++cueCount <= MAX_CUE_GROUPS) { "Too many subtitle cues" }
            starts += minutes.toLong() * 60_000 + seconds.toInt() * 1_000 + fraction.padEnd(3, '0').toInt() - offset
            cursor = match.range.last + 1
        }
        val lyric = trimmed.substring(cursor).trim()
        starts.forEach { time -> lines.getOrPut(time) { mutableListOf() }.add(lyric) }
    }
    require(lines.values.any { group -> group.any { it.isNotEmpty() } }) { "No timestamped lyrics" }
    return { positionMs -> lines.floorEntry(positionMs)?.value.orEmpty().joinToString("\n") }
}
