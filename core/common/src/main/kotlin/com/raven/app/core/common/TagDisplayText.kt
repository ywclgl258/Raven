package com.raven.app.core.common

/**
 * Display-only normalization for tag labels: strips the leading `#` hashtag marker some sites
 * (Hanime1) embed in tag names and converts Traditional Chinese labels to Simplified for the
 * zh-CN UI. Slugs and search queries keep their raw form.
 */
object TagDisplayText {
    private val VERBATIM_NAMESPACES = setOf("author", "artist", "character", "group", "circle", "language")

    /** [namespace] values that name people or languages keep their original script and `#`. */
    fun display(raw: String, namespace: String? = null): String {
        val trimmed = raw.trim()
        val ns = namespace?.trim()?.lowercase()
        if (ns != null && ns in VERBATIM_NAMESPACES) return trimmed
        val stripped = if (trimmed.startsWith("#")) trimmed.substring(1).trim() else trimmed
        return ChineseScriptNormalizer.toSimplified(stripped.ifEmpty { trimmed })
    }
}
