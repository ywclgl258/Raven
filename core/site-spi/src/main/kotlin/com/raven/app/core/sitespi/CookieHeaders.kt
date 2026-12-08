package com.raven.app.core.sitespi

/** Formats [cookies] as a `Cookie` header value (`a=1; b=2`), skipping blank names and retaining empty values. */
fun formatCookieHeader(cookies: Map<String, String>): String = buildString {
    for ((name, value) in cookies) {
        val trimmedName = name.trim()
        if (trimmedName.isEmpty()) continue
        if (isNotEmpty()) append("; ")
        append(trimmedName).append('=').append(value.trim())
    }
}

/** Omit the header for an empty candidate jar. Some existing handshakes replay stored pairs verbatim. */
fun cookieRequestHeaders(cookies: Map<String, String>, preserveStoredPairs: Boolean = false): Map<String, String> {
    if (cookies.isEmpty()) return emptyMap()
    val header = if (preserveStoredPairs) {
        cookies.entries.joinToString("; ") { (name, value) -> "$name=$value" }
    } else {
        formatCookieHeader(cookies)
    }
    return mapOf("Cookie" to header)
}
