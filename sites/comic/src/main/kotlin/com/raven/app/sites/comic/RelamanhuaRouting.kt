package com.raven.app.sites.comic

import kotlinx.serialization.json.JsonObject
import com.raven.app.core.sitespi.safePrimitiveContent

internal fun RelamanhuaSitePlugin.extractPathWord(url: String): String? {
    val parsed = ComicUrl.parse(url) ?: return null
    val segments = parsed.pathSegments
    return when {
        segments.firstOrNull() == "comic" -> segments.getOrNull(1)?.takeIf { it.isNotBlank() }
        segments.firstOrNull() == "v2h5" && segments.getOrNull(1) == "details" ->
            segments.getOrNull(3)?.takeIf { it.isNotBlank() }
        segments.firstOrNull() == "v2h5" && segments.getOrNull(1) == "comicContent" ->
            segments.getOrNull(2)?.takeIf { it.isNotBlank() }
        else -> null
    }
}

internal fun RelamanhuaSitePlugin.parseChapterUuid(url: String): String? {
    val parsed = ComicUrl.parse(url) ?: return null
    val segments = parsed.pathSegments
    val chIdx = segments.indexOf("chapter")
    if (chIdx >= 0) {
        return segments.getOrNull(chIdx + 1)?.takeIf { it.isNotBlank() }
    }
    if (segments.firstOrNull() == "v2h5" && segments.getOrNull(1) == "comicContent") {
        return segments.getOrNull(3)?.takeIf { it.isNotBlank() }
    }
    return null
}

internal fun JsonObject.safePrimitiveBoolean(name: String): Boolean? =
    this[name].safePrimitiveContent()?.toBooleanStrictOrNull()
