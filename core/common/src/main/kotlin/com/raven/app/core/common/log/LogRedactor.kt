package com.raven.app.core.common.log

import java.net.URI
import java.net.URISyntaxException

/**
 * Conservative redaction for anything that could be a credential.
 *
 * Applied twice on purpose: once before a line reaches a sink (so secrets never land on disk) and
 * again when assembling the upload report (defense in depth against older rotated files).
 */
object LogRedactor {
    private const val REPLACEMENT = "[redacted]"
    private const val MAX_LINE_CHARS = 4_000

    private val secretKeyValue = Regex(
        "(?i)\\b(password|passwd|pwd|authorization|auth|token|access_token|refresh_token|secret|api[_-]?key|signature|sig)\\b" +
            "(\\s*[:=]\\s*)(\"?)((?:(?:bearer|basic|digest)\\s+)?[^\\s\"&,;]+)",
    )
    private val cookieHeaderValue = Regex(
        "(?im)\\b((?:set-)?cookie)(\\s*:\\s*)([^\\r\\n]+)",
    )
    private val cookieKeyParam = Regex(
        "(?i)\\b(cookie|set-cookie)(\\s*=\\s*)(\"?)([^\\s\"&,;]+)",
    )
    private val bearerToken = Regex("(?i)\\b(bearer|basic)\\s+[A-Za-z0-9._~+/=-]{8,}")
    private val urlSecretQuery = Regex(
        "(?i)([?&](?:token|key|sig|signature|password|passwd|pwd|auth|session|code)=)[^&#\\s]+",
    )
    private val sessionCookieValue = Regex("(?i)\\b([A-Za-z0-9_-]{2,24})=(?:[A-Za-z0-9%._-]{20,})")
    private val privateKeyMarker = Regex("-----(BEGIN|END) ([A-Z0-9 ]{0,48}PRIVATE KEY)-----")
    private val url = Regex("(?i)(?:\\b[a-z][a-z0-9+.-]{0,20}://|(?<![\\w:/])//)[^\\s<>\"'`]+")
    private val requestPath = Regex("(?<![\\w:/])/(?!/)[^\\s<>\"'`]+")
    private val searchValue = Regex(
        "(?i)(?<![\\w-])([\"']?(?:search(?:[ _-]?(?:query|term|keyword))?|query|q|keywords?|kw|安装ID)" +
            "[\"']?\\s*[:=]\\s*)[^\\r\\n]*",
    )

    fun redact(input: String): String {
        if (input.isEmpty()) return input
        return redactPatterns(clipLeading(input, MAX_LINE_CHARS))
    }

    /** Redacts the input before clipping the tail so multi-line key blocks stay intact. */
    fun redactMultiline(input: String, maxTailChars: Int = Int.MAX_VALUE): String {
        if (input.isEmpty()) return input
        val redacted = redactPatterns(input)
        if (maxTailChars <= 0 || redacted.length <= maxTailChars) return redacted
        return "…(已截断前部)\n" + redacted.takeLast(maxTailChars)
    }

    private fun clipLeading(input: String, maxChars: Int): String =
        if (input.length <= maxChars) input else input.take(maxChars) + "…(已截断)"

    private fun redactPatterns(input: String): String {
        var text = stripPrivateKeyBlocks(input)
        text = url.replace(text) { redactUrl(it.value) }
        text = requestPath.replace(text, REPLACEMENT)
        text = cookieHeaderValue.replace(text) { "${it.groupValues[1]}${it.groupValues[2]}$REPLACEMENT" }
        text = cookieKeyParam.replace(text) { "${it.groupValues[1]}${it.groupValues[2]}${it.groupValues[3]}$REPLACEMENT" }
        text = secretKeyValue.replace(text) { "${it.groupValues[1]}${it.groupValues[2]}${it.groupValues[3]}$REPLACEMENT" }
        text = bearerToken.replace(text) { "${it.groupValues[1]} $REPLACEMENT" }
        text = urlSecretQuery.replace(text) { it.groupValues[1] + REPLACEMENT }
        text = searchValue.replace(text) { it.groupValues[1] + REPLACEMENT }
        return sessionCookieValue.replace(text) { "${it.groupValues[1]}=$REPLACEMENT" }
    }

    /** Scan only bounded markers, keeping one cursor even when a block is incomplete. */
    private fun stripPrivateKeyBlocks(input: String): String {
        var result: StringBuilder? = null
        var cursor = 0
        var depth = 0
        var outerLabel: String? = null
        for (marker in privateKeyMarker.findAll(input)) {
            val (kind, label) = marker.destructured
            when {
                kind == "BEGIN" -> {
                    if (depth == 0) {
                        val output = result ?: StringBuilder().also { result = it }
                        output.append(input, cursor, marker.range.first).append("$REPLACEMENT(private key)")
                        outerLabel = label
                    }
                    depth++
                }
                depth > 1 -> depth--
                depth == 1 && label == outerLabel -> {
                    depth = 0
                    cursor = marker.range.last + 1
                }
            }
        }
        return result?.apply { if (depth == 0) append(input, cursor, input.length) }?.toString() ?: input
    }

    /** Returns the URL origin without user info, path, query, or fragment. */
    fun redactUrl(url: String): String {
        val uri = try {
            URI(url)
        } catch (_: URISyntaxException) {
            return REPLACEMENT
        }
        val host = uri.host ?: return REPLACEMENT
        val scheme = uri.scheme?.let { "$it:" }.orEmpty()
        val port = if (uri.port >= 0) ":${uri.port}" else ""
        return "$scheme//$host$port"
    }

    /** Strips a site cookie jar dump to key names only, so logs stay useful without leaking values. */
    fun cookieNames(raw: String): String = raw.split(';', '\n')
        .mapNotNull { part -> part.substringBefore('=').trim().takeIf { it.isNotEmpty() } }
        .joinToString(", ")
}
