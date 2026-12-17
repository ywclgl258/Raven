package com.raven.app.core.common

/**
 * Display-only normalization for tag labels: strips the leading `#` hashtag marker some sites
 * (Hanime1) embed in tag names and converts Traditional Chinese labels to Simplified for the
 * zh-CN UI. Slugs and search queries keep their raw form.
 */
object TagDisplayText {
    fun display(raw: String): String {
        val trimmed = raw.trim()
        val stripped = if (trimmed.startsWith("#")) trimmed.substring(1).trim() else trimmed
        return ChineseScriptNormalizer.toSimplified(stripped.ifEmpty { trimmed })
    }
}
