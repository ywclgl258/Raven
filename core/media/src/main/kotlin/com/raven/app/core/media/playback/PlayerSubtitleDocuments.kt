@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.playback

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.text.Cue
import androidx.media3.extractor.text.CuesWithTiming
import androidx.media3.extractor.text.DefaultSubtitleParserFactory
import androidx.media3.extractor.text.SubtitleParser
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.CancellationException

/** One document's cues on the video's position clock, independent of the video seek buffer. */
class PlayerExternalSubtitle internal constructor(
    val label: String,
    samples: List<CuesWithTiming>,
) {
    private val cues = samples.sortedBy(CuesWithTiming::startTimeUs)
    private val prefixEnds = LongArray(cues.size)
    private val changeTimes = buildSet {
        var lastEnd = Long.MIN_VALUE
        cues.forEachIndexed { index, group ->
            prefixEnds[index] = maxOf(lastEnd, group.endTimeUs)
            lastEnd = prefixEnds[index]
            add(group.startTimeUs)
            add(group.endTimeUs)
        }
    }.sorted().toLongArray()

    fun cuesAt(positionMs: Long, offsetMs: Int): List<Cue> {
        val timeUs = (positionMs - offsetMs) * 1_000L
        val first = firstAfter(prefixEnds, timeUs)
        if (first == cues.size) return emptyList()
        return buildList {
            for (i in first until cues.size) {
                val group = cues[i]
                if (group.startTimeUs > timeUs) break
                if (group.endTimeUs > timeUs) addAll(group.cues)
            }
        }
    }

    fun timeToNextCueChangeMs(positionMs: Long, offsetMs: Int): Long? {
        val timeUs = (positionMs - offsetMs) * 1_000L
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

/** All URI access and parsing run on I/O. Private associations stay on the selecting device. */
internal class PlayerSubtitleDocuments(context: Context) {
    private val resolver = context.contentResolver
    private val preferences by lazy { context.getSharedPreferences("raven_video_subtitles", Context.MODE_PRIVATE) }

    fun rememberedUri(mediaKey: String): Uri? = synchronized(grantLock) {
        preferences.getString(mediaKey, null)?.let(Uri::parse)
    }

    fun hasReadGrant(uri: Uri): Boolean =
        resolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }

    fun read(uri: Uri): PlayerSubtitleDocument {
        require(uri.scheme == "content") { "Expected a document URI" }
        val label = queryDisplayName(uri) ?: uri.lastPathSegment?.substringAfterLast('/') ?: "本地字幕"
        val mime = when (label.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
            "srt" -> MimeTypes.APPLICATION_SUBRIP
            "vtt" -> MimeTypes.TEXT_VTT
            "ass", "ssa" -> MimeTypes.TEXT_SSA
            else -> when (resolver.getType(uri)?.lowercase(Locale.ROOT)) {
                MimeTypes.APPLICATION_SUBRIP, "text/srt", "application/srt" -> MimeTypes.APPLICATION_SUBRIP
                MimeTypes.TEXT_VTT -> MimeTypes.TEXT_VTT
                MimeTypes.TEXT_SSA, "text/ass", "text/ssa", "application/x-ass", "application/x-ssa" -> MimeTypes.TEXT_SSA
                else -> throw UnsupportedSubtitleException()
            }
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
        } catch (_: RuntimeException) {
            throw UnsupportedSubtitleException()
        }
        if (cueGroups.isEmpty()) throw UnsupportedSubtitleException()
        return PlayerSubtitleDocument(uri, mime, bytes, PlayerExternalSubtitle(label.take(160), cueGroups))
    }

    fun remember(mediaKey: String, uri: Uri): Boolean = synchronized(grantLock) {
        val previous = preferences.getString(mediaKey, null)
        val owned = preferences.getStringSet(OWNED_GRANTS, emptySet()).orEmpty().toMutableSet()
        if (!hasReadGrant(uri)) {
            try {
                resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                owned += uri.toString()
            } catch (_: SecurityException) {
                return@synchronized false
            }
        }
        preferences.edit().putString(mediaKey, uri.toString()).putStringSet(OWNED_GRANTS, owned).apply()
        if (previous != null && previous != uri.toString()) releaseUnusedGrant(previous)
        true
    }

    fun forget(mediaKey: String, expectedUri: Uri? = null) = synchronized(grantLock) {
        val previous = preferences.getString(mediaKey, null) ?: return@synchronized
        if (expectedUri != null && previous != expectedUri.toString()) return@synchronized
        preferences.edit().remove(mediaKey).apply()
        releaseUnusedGrant(previous)
    }

    private fun releaseUnusedGrant(uri: String) {
        val owned = preferences.getStringSet(OWNED_GRANTS, emptySet()).orEmpty()
        if (uri !in owned || preferences.all.values.any { it == uri }) return
        runCatching { resolver.releasePersistableUriPermission(Uri.parse(uri), Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        preferences.edit().putStringSet(OWNED_GRANTS, owned - uri).apply()
    }

    private fun queryDisplayName(uri: Uri): String? = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0)?.substringAfterLast('/')?.substringAfterLast('\\') else null
        }
    }.getOrNull()

    private companion object {
        const val MAX_SUBTITLE_BYTES = 2 * 1024 * 1024
        const val MAX_CUE_GROUPS = 25_000
        const val OWNED_GRANTS = "owned_uri_grants"
        val grantLock = Any()
    }
}

internal class UnsupportedSubtitleException : IllegalArgumentException()
