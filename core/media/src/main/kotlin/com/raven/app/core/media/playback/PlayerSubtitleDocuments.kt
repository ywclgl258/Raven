@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.playback

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.util.AtomicFile
import android.util.Xml
import androidx.core.net.toUri
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.C
import androidx.media3.common.text.Cue
import androidx.media3.extractor.text.CuesWithTiming
import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.media.storage.AtomicFiles
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.Locale
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.xmlpull.v1.XmlPullParser

private class SubtitleIndex(
    val cues: List<CuesWithTiming>,
    val prefixEnds: LongArray,
    val changeTimes: LongArray,
)

/** Send only times, retaining the original styled Media3 cues and document metadata. */
private fun indexSubtitles(samples: List<CuesWithTiming>): SubtitleIndex {
    if (samples.isEmpty()) return SubtitleIndex(emptyList(), longArrayOf(), longArrayOf())
    return checkNotNull(RustParsers.request(141, {
        int(samples.size)
        samples.forEach { group ->
            long(group.startTimeUs)
            long(group.endTimeUs)
        }
    }) {
        val order = indices(samples.size)
        require(order.size == samples.size)
        val cues = order.map(samples::get)
        val prefixEnds = LongArray(order.size) { long() }
        val changeCount = int()
        require(changeCount in 0..2 * samples.size)
        val changes = LongArray(changeCount) { long() }
        SubtitleIndex(cues, prefixEnds, changes)
    }) { "Rust subtitle index (op 141) unavailable" }
}

/** One document's cues on the video's position clock, independent of the video seek buffer. */
class PlayerExternalSubtitle internal constructor(
    val label: String,
    samples: List<CuesWithTiming>,
) {
    private val timeline = indexSubtitles(samples)

    fun cuesAt(positionMs: Long, offsetMs: Int): List<Cue> {
        val timeUs = (positionMs - offsetMs) * 1_000L
        val cues = timeline.cues
        val first = firstAfter(timeline.prefixEnds, timeUs)
        if (first == cues.size) return emptyList()
        return buildList {
            for (i in first until cues.size) {
                val group = cues[i]
                if (group.startTimeUs > timeUs) break
                if (group.endTimeUs > timeUs) addAll(group.cues)
            }
        }
    }

    /** Flattens cue groups into timestamped lyric lines for the full-screen lyrics page. */
    internal fun toLyricLines(): List<AudioLyricLine> = timeline.cues.mapNotNull { group ->
        val text = group.cues.mapNotNull { it.text }.joinToString("\n").trim()
        if (text.isEmpty() || group.startTimeUs == C.TIME_UNSET) {
            null
        } else {
            AudioLyricLine(group.startTimeUs / 1_000L, group.endTimeUs / 1_000L, text)
        }
    }

    fun timeToNextCueChangeMs(positionMs: Long, offsetMs: Int): Long? {
        val timeUs = (positionMs - offsetMs) * 1_000L
        val changeTimes = timeline.changeTimes
        val next = changeTimes.getOrNull(firstAfter(changeTimes, timeUs)) ?: return null
        return (next - timeUs + 999L) / 1_000L
    }

    private fun firstAfter(ordered: LongArray, value: Long): Int {
        var low = 0
        var high = ordered.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (ordered[mid] <= value) low = mid + 1 else high = mid
        }
        return low
    }
}

enum class ExternalSubtitleLoadResult {
    LOADED,
    SESSION_ONLY,
    UNSUPPORTED,
    UNAVAILABLE,
    IGNORE,
}

internal const val EXTERNAL_SUBTITLE_TRACK_ID = "raven-external-subtitle"

internal class PlayerSubtitleDocument(
    uri: Uri,
    val mimeType: String,
    val bytes: ByteArray,
    val subtitle: PlayerExternalSubtitle,
) {
    val configuration: MediaItem.SubtitleConfiguration = MediaItem.SubtitleConfiguration.Builder(uri)
        .setId(EXTERNAL_SUBTITLE_TRACK_ID)
        .setMimeType(mimeType)
        .setLabel(subtitle.label)
        .build()

    fun format(): Format = Format.Builder()
        .setId(configuration.id)
        .setLabel(configuration.label)
        .setSampleMimeType(configuration.mimeType)
        .build()
}

@Serializable
private data class SubtitleAssociations(
    val byMedia: Map<String, String> = emptyMap(),
    val owned: Set<String> = emptySet(),
)

/** All URI access and parsing run on I/O. Private associations stay on the selecting device. */
internal class PlayerSubtitleDocuments(context: Context) {
    private val resolver = context.contentResolver
    private val file by lazy { File(context.filesDir, "raven_video_subtitles.json") }
    private val app by lazy { context.applicationContext }

    private fun associations(): SubtitleAssociations {
        if (file.exists()) return Json.decodeFromString<SubtitleAssociations>(file.readText())
        val legacy = File(app.dataDir, "shared_prefs/raven_video_subtitles.xml")
        if (!legacy.exists() && !File("${legacy.path}.bak").exists()) return SubtitleAssociations()
        val byMedia = mutableMapOf<String, String>()
        val owned = mutableSetOf<String>()
        AtomicFile(legacy).openRead().use { input ->
            val parser = Xml.newPullParser()
            parser.setInput(input, "UTF-8")
            parser.nextTag()
            parser.require(XmlPullParser.START_TAG, null, "map")
            while (parser.nextTag() == XmlPullParser.START_TAG) {
                val key = parser.getAttributeValue(null, "name") ?: throw IOException("Missing subtitle key")
                when {
                    parser.name == "string" -> byMedia[key] = parser.nextText()
                    parser.name == "set" && key == "owned_uri_grants" -> {
                        while (parser.nextTag() == XmlPullParser.START_TAG) {
                            parser.require(XmlPullParser.START_TAG, null, "string")
                            owned += parser.nextText()
                        }
                    }
                    else -> throw IOException("Unexpected subtitle preference")
                }
            }
        }
        val imported = SubtitleAssociations(byMedia, owned)
        tryMediaOperation("PlayerSubtitle", "Could not migrate subtitle associations") {
            save(imported)
            if (!app.deleteSharedPreferences("raven_video_subtitles")) {
                RavenLog.w("PlayerSubtitle", "Could not remove legacy subtitle associations")
            }
        }
        return imported
    }

    private fun save(state: SubtitleAssociations) {
        AtomicFiles.writeText(file, Json.encodeToString(SubtitleAssociations.serializer(), state))
    }

    fun rememberedUri(mediaKey: String): Uri? = synchronized(grantLock) {
        tryMediaOperation("PlayerSubtitle", "Could not read subtitle associations") {
            associations().byMedia[mediaKey]?.let(Uri::parse)
        }
    }

    fun hasReadGrant(uri: Uri): Boolean =
        resolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }

    fun read(uri: Uri): PlayerSubtitleDocument {
        require(uri.scheme == "content") { "Expected a document URI" }
        // Remote subtitles are normalized to a parsed document before reaching this path.
        val label = queryDisplayName(uri) ?: uri.lastPathSegment?.substringAfterLast('/') ?: "本地字幕"
        val mime = subtitleMimeTypes[label.substringAfterLast('.', "").lowercase(Locale.ROOT)]
            ?: when (resolver.getType(uri)?.lowercase(Locale.ROOT)) {
                MimeTypes.APPLICATION_SUBRIP, "text/srt", "application/srt" -> MimeTypes.APPLICATION_SUBRIP
                MimeTypes.TEXT_VTT -> MimeTypes.TEXT_VTT
                MimeTypes.TEXT_SSA, "text/ass", "text/ssa", "application/x-ass", "application/x-ssa" -> MimeTypes.TEXT_SSA
                else -> throw UnsupportedSubtitleException()
            }
        val bytes = resolver.openInputStream(uri)?.use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                if (output.size() + count > MAX_SUBTITLE_BYTES) throw UnsupportedSubtitleException()
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        } ?: throw IOException("Subtitle document is unavailable")
        return PlayerSubtitleDocument(uri, mime, bytes, parseSubtitleDocument(label, mime, bytes))
    }

    fun remember(mediaKey: String, uri: Uri): Boolean = synchronized(grantLock) {
        val state = associations()
        val value = uri.toString()
        val acquired = !hasReadGrant(uri)
        if (acquired) {
            try {
                resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: SecurityException) {
                return@synchronized false
            }
        }
        val updated = state.copy(
            byMedia = state.byMedia + (mediaKey to value),
            owned = if (acquired) state.owned + value else state.owned,
        )
        try {
            replace(updated, state.byMedia[mediaKey])
        } catch (error: IOException) {
            if (acquired && value !in state.byMedia.values) releaseGrant(value)
            throw error
        }
        true
    }

    fun forget(mediaKey: String, expectedUri: Uri? = null) = synchronized(grantLock) {
        tryMediaOperation("PlayerSubtitle", "Could not forget subtitle association") {
            val state = associations()
            val previous = state.byMedia[mediaKey] ?: return@tryMediaOperation
            if (expectedUri != null && previous != expectedUri.toString()) return@tryMediaOperation
            replace(state.copy(byMedia = state.byMedia - mediaKey), previous)
        }
        Unit
    }

    private fun replace(state: SubtitleAssociations, previous: String?) {
        if (previous != null && previous in state.owned && previous !in state.byMedia.values) {
            save(state.copy(owned = state.owned - previous))
            releaseGrant(previous)
        } else {
            save(state)
        }
    }

    private fun releaseGrant(uri: String) {
        tryMediaOperation("PlayerSubtitle", "Could not release subtitle permission") {
            try {
                resolver.releasePersistableUriPermission(uri.toUri(), Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (error: SecurityException) {
                // A provider can revoke a previously owned grant before the association is removed.
                RavenLog.w("PlayerSubtitle", "Could not release persisted subtitle permission", error)
            }
        }
    }

    private fun queryDisplayName(uri: Uri): String? =
        tryMediaOperation("PlayerSubtitle", "Could not read subtitle display name") {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0)?.substringAfterLast('/')?.substringAfterLast('\\') else null
            }
        }

    private companion object {
        val grantLock = Any()
    }
}

internal class UnsupportedSubtitleException : IllegalArgumentException()
