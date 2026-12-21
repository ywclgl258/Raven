package com.raven.app.core.media.cast

import com.raven.app.core.common.RustParsers
import java.io.IOException
import java.net.URI
import java.util.Locale

internal object LanCastHlsPlaylist {
    const val MIME_HLS = "application/vnd.apple.mpegurl"
    private const val MANIFEST_PREFIX = "#EXTM3U"
    private val uriAttribute = Regex("([,:])URI=\"([^\"]*)\"")

    /** Resolves relative references and marks variant, rendition, and report URIs as playlists. */
    fun rewrite(playlist: String, baseUri: String, mapChild: (String, Boolean) -> String): String {
        val base = parse(baseUri)
        // A mapping may allocate a proxy route. Complete and validate the plan before the first callback.
        nativePlan(playlist)?.let { parts ->
            return buildString(playlist.length) {
                for (part in parts) {
                    append(part.literal)
                    part.reference?.let { append(mapChild(resolve(base, it), part.manifest)) }
                }
            }
        }
        var nextIsManifest = false
        return buildString(playlist.length) {
            playlist.removePrefix("\uFEFF").lineSequence().forEach { line ->
                val trimmed = line.trim()
                when {
                    trimmed.isEmpty() -> Unit
                    !trimmed.startsWith('#') -> {
                        append(mapChild(resolve(base, trimmed), nextIsManifest))
                        nextIsManifest = false
                    }
                    trimmed.startsWith("#EXT-X-CONTENT-STEERING:") -> return@forEach
                    trimmed.startsWith("#EXT-X-") -> {
                        val tag = trimmed.substringBefore(':')
                        if (tag == "#EXT-X-STREAM-INF") nextIsManifest = true
                        val playlistAttribute = when (tag) {
                            "#EXT-X-MEDIA", "#EXT-X-I-FRAME-STREAM-INF", "#EXT-X-IMAGE-STREAM-INF", "#EXT-X-RENDITION-REPORT" -> true
                            else -> false
                        }
                        append(uriAttribute.replace(trimmed) { match ->
                            val uri = match.groupValues[2]
                            val proxied = if (uri.startsWith("data:", ignoreCase = true)) {
                                uri
                            } else {
                                mapChild(resolve(base, uri), playlistAttribute)
                            }
                            "${match.groupValues[1]}URI=\"$proxied\""
                        })
                    }
                    else -> append(trimmed)
                }
                append('\n')
            }
        }
    }

    internal data class Part(val literal: String, val reference: String? = null, val manifest: Boolean = false)

    internal fun nativePlan(playlist: String): List<Part>? = RustParsers.parseText(700, playlist) {
        buildList {
            while (true) {
                val literal = text()
                val role = int().also { require(it in 0..2) }
                if (role == 0) {
                    add(Part(literal))
                    break
                }
                add(Part(literal, text(), role == 2))
            }
        }
    }

    fun isManifestPrefix(prefix: ByteArray, size: Int): Boolean {
        val offset = if (size >= 3 && prefix[0] == 0xEF.toByte() && prefix[1] == 0xBB.toByte() &&
            prefix[2] == 0xBF.toByte()
        ) 3 else 0
        return size - offset >= MANIFEST_PREFIX.length && MANIFEST_PREFIX.indices.all {
            prefix[offset + it] == MANIFEST_PREFIX[it].code.toByte()
        }
    }

    fun isHlsUrl(uri: String): Boolean = extensionFor(uri) == "m3u8"

    fun extensionFor(uri: String): String? {
        val ext = uri.substringBefore('?').substringBefore('#').substringAfterLast('/')
            .substringAfterLast('.', "").lowercase(Locale.ROOT)
        return ext.takeIf { it in setOf("m3u8", "ts", "m4s", "mp4", "m4v", "mkv", "webm", "mov", "aac", "vtt", "key") }
    }

    fun mimeTypeFor(uri: String): String = when (extensionFor(uri)) {
        "m3u8" -> MIME_HLS
        "ts" -> "video/mp2t"
        "m4s", "mp4", "m4v" -> "video/mp4"
        "mkv" -> "video/x-matroska"
        "webm" -> "video/webm"
        "mov" -> "video/quicktime"
        "aac" -> "audio/aac"
        "vtt" -> "text/vtt"
        else -> "application/octet-stream"
    }

    private fun resolve(base: URI, reference: String): String {
        if (reference.isEmpty()) throw IOException("HLS 清单包含空地址")
        // URI.resolve treats a query-only reference as a sibling instead of the same path.
        val resolved = if (reference.startsWith('?')) {
            parse(base.toString().substringBefore('#').substringBefore('?') + reference)
        } else {
            base.resolve(parse(reference))
        }
        if (!isHttpUri(resolved)) throw IOException("HLS 清单包含不支持的地址")
        return resolved.toString().substringBefore('#')
    }

    fun isHttpUrl(raw: String): Boolean =
        raw == raw.trim() && parseLanCastUri(raw)?.let(::isHttpUri) == true

    private fun isHttpUri(uri: URI): Boolean =
        (uri.scheme.equals("https", true) || uri.scheme.equals("http", true)) &&
            uri.host != null && uri.rawUserInfo == null

    private fun parse(value: String): URI = try {
        URI(value)
    } catch (_: java.net.URISyntaxException) {
        throw IOException("HLS 清单包含无效地址")
    }
}
