package com.raven.app.sites.comic

import com.raven.app.core.model.SiteDescriptor
import org.jsoup.nodes.Document

/** E-Hentai URL 解析（纯函数，供 `EhSharedEngine` 复用）。 */

internal const val EH_MAX_URL_LENGTH: Int = 4096

/**
 * Parses an EH feed URL or cursor. Over-long search URLs drop their generated `f_search` query
 * (which the request rebuilds) so long searches remain followable instead of failing URL limits.
 */
internal fun ehParseCursorUrl(raw: String): ComicUrl? {
    val trimmed = raw.trim()
    ComicUrl.parseStrictHttps(trimmed)?.let { return it }
    if (trimmed.length <= EH_MAX_URL_LENGTH) return null
    val base = trimmed.substringBefore('?')
    val query = trimmed.substringAfter('?', "")
    val kept = query.split('&').filter { it.isNotEmpty() && !it.startsWith("f_search=", ignoreCase = true) }
    val compact = if (kept.isEmpty()) base else "$base?${kept.joinToString("&")}"
    return ComicUrl.parseStrictHttps(compact)
}

private fun ehNormalizeCursor(candidate: String, descriptor: SiteDescriptor): String? {
    val parsed = ehParseCursorUrl(candidate) ?: return null
    if (!descriptor.matchesHost(parsed.host)) return null
    return if (candidate.length <= EH_MAX_URL_LENGTH) candidate else parsed.toString()
}

internal fun ehExtractNextCursor(doc: Document, baseUrl: String, descriptor: SiteDescriptor): String? {
        doc.selectFirst("a#unext[href]")?.absUrl("href")?.let { candidate ->
            ehNormalizeCursor(candidate, descriptor)?.let { return it }
        }
        return doc.select(".ptt a[href]")
            .lastOrNull()
            ?.takeIf { it.text().contains('>') }
            ?.absUrl("href")
            ?.takeIf { it != baseUrl }
            ?.let { ehNormalizeCursor(it, descriptor) }
    }

internal fun ehCanonicalGalleryUrl(raw: String, descriptor: SiteDescriptor): String? {
        val parsed = ComicUrl.parseStrictHttps(raw)?.takeIf { descriptor.matchesHost(it.host) } ?: return null
        val match = EhSharedEngine.GALLERY_PATH_REGEX.matchEntire(parsed.encodedPath) ?: return null
        return "https://${descriptor.defaultHost}/g/${match.groupValues[1]}/${match.groupValues[2]}/"
    }

internal fun ehExtractPageIndex(raw: String, descriptor: SiteDescriptor): Int? {
        val parsed = ComicUrl.parseStrictHttps(raw)?.takeIf { descriptor.matchesHost(it.host) } ?: return null
        return EhSharedEngine.IMAGE_PATH_REGEX.matchEntire(parsed.encodedPath)
            ?.groupValues?.get(3)?.toIntOrNull()?.takeIf { it > 0 }
    }

internal fun ehResolveHttps(raw: String, baseUrl: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        val resolved = ComicUrl.parse(baseUrl)?.resolve(trimmed) ?: ComicUrl.parse(trimmed) ?: return ""
        return if (resolved.isHttps) resolved.toString() else ""
    }

internal fun ehExtractCssImageUrl(style: String, baseUrl: String): String =
        EhSharedEngine.CSS_URL_REGEX.find(style)?.groupValues?.get(1)?.let { ehResolveHttps(it, baseUrl) }.orEmpty()

private val EH_THUMB_MIRROR_HOSTS = setOf("exhentai.org", "www.exhentai.org", "s.exhentai.org")

/**
 * ExHentai serves preview thumbnails from `exhentai.org/t/` or `s.exhentai.org/t/`, which require
 * the site session cookie; Raven's image transport intentionally sends no credentials. The same
 * thumbnail paths are published on the public `ehgt.org` image host without the `/t/` segment,
 * so detail previews and feed covers are rewritten to that no-cookie mirror.
 */
internal fun ehNormalizeThumbUrl(raw: String, baseUrl: String): String {
    val resolved = ehResolveHttps(raw, baseUrl)
    if (resolved.isEmpty()) return ""
    val parsed = ComicUrl.parseStrictHttps(resolved) ?: return ""
    if (parsed.host.lowercase() !in EH_THUMB_MIRROR_HOSTS || !parsed.encodedPath.startsWith("/t/")) return resolved
    val suffix = parsed.encodedPath.removePrefix("/t/").takeIf { it.isNotBlank() } ?: return resolved
    val query = parsed.rawQuery?.let { "?$it" }.orEmpty()
    return "https://ehgt.org/$suffix$query"
}
