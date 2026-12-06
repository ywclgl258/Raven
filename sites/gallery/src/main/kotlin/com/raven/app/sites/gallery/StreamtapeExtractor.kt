package com.raven.app.sites.gallery

import com.raven.app.core.common.UrlSanitizer
import org.jsoup.Jsoup

/**
 * Extracts direct playable MP4 stream URLs from Streamtape embed HTML pages (`robotlink` /
 * `ideoolink` JS substring obfuscation).
 */
internal object StreamtapeExtractor {
    private val STREAM_HOSTS = setOf(
        "streamtape.com",
        "streamtape.to",
        "streamtape.net",
        "streamta.pe",
        "stape.fun",
        "tapecontent.net",
    )

    private val ASSIGN_REGEX = Regex(
        """getElementById\(\s*(['"])(robotlink|ideoolink|norobotlink)\1\s*\)\.innerHTML\s*=\s*([^;]+);""",
    )
    private val TERM_REGEX = Regex(
        """(?:\(\s*(['"])([^'"]+)\1\s*\)((?:\.substring\(\d+\))+)|(['"])([^'"]*)\4)""",
    )
    private val SUBSTRING_ARG_REGEX = Regex("""\.substring\((\d+)\)""")

    fun isStreamtapeUrl(url: String): Boolean {
        val host = UrlSanitizer.extractHost(url) ?: return false
        return STREAM_HOSTS.any { candidate -> UrlSanitizer.hostMatchesDomain(host, candidate) }
    }

    fun extractVideoUrl(embedHtml: String): String? {
        val matches = ASSIGN_REGEX.findAll(embedHtml).toList()
        if (matches.isEmpty()) return null
        val preferred = matches.lastOrNull { it.groupValues[2] == "robotlink" } ?: matches.last()
        val assembled = evaluateExpression(preferred.groupValues[3]) ?: return null
        val normalized = normalizeStreamUrl(assembled) ?: return null
        if (!normalized.contains("get_video", ignoreCase = true) || !isStreamtapeUrl(normalized)) {
            return null
        }
        return if ("stream=1" in normalized) normalized else "$normalized&stream=1"
    }

    fun extractPosterUrl(embedHtml: String): String? {
        val doc = Jsoup.parse(embedHtml)
        val poster = doc.selectFirst("video[poster]")?.attr("poster")?.trim().orEmpty()
            .ifBlank { doc.selectFirst("meta[property=og:image]")?.attr("content")?.trim().orEmpty() }
        return poster.takeIf { it.startsWith("https://", ignoreCase = true) || it.startsWith("http://", ignoreCase = true) }
    }

    private fun evaluateExpression(expr: String): String? {
        val terms = TERM_REGEX.findAll(expr).toList()
        if (terms.isEmpty()) return null
        val sb = StringBuilder()
        terms.forEach { match ->
            val subLiteral = match.groupValues[2]
            if (subLiteral.isNotEmpty()) {
                val dropCount = SUBSTRING_ARG_REGEX.findAll(match.groupValues[3])
                    .sumOf { it.groupValues[1].toIntOrNull() ?: 0 }
                if (dropCount in 0..subLiteral.length) {
                    sb.append(subLiteral.drop(dropCount))
                }
            } else {
                sb.append(match.groupValues[5])
            }
        }
        return sb.toString().trim().takeIf(String::isNotEmpty)
    }

    private fun normalizeStreamUrl(raw: String): String? {
        val url = when {
            raw.startsWith("https://", ignoreCase = true) -> raw
            raw.startsWith("http://", ignoreCase = true) -> "https://" + raw.removePrefix("http://").removePrefix("HTTP://")
            raw.startsWith("//") -> "https:$raw"
            raw.startsWith("/") -> "https:/$raw"
            else -> return null
        }
        return UrlSanitizer.normalizeHttpsUrl(url)
    }
}
