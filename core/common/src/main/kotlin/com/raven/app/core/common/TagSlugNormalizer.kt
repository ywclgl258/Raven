package com.raven.app.core.common

import java.util.Locale

/**
 * Pure slug normalization helpers shared by [TagDictionary] and its index layers.
 *
 * Kept package-internal so the public `TagDictionary` companion remains the single external API
 * surface while the string handling lives in one place.
 */
internal object TagSlugNormalizer {
    private val separatorRegex = Regex("[_\\-]+")
    private val multiSpaceRegex = Regex("\\s+")

    fun normalizeNamespace(raw: String?): String =
        raw?.trim()?.lowercase(Locale.ROOT).orEmpty()

    /**
     * Splits optional leading `-` exclusion and `namespace:` prefix.
     * Returns `(normalizedNamespace, barePart)`.
     */
    fun splitNamespace(raw: String): Pair<String, String> {
        val cleaned = raw.trim().removePrefix("-").trim()
        val colonIdx = cleaned.indexOf(':')
        if (colonIdx > 0 && colonIdx < cleaned.lastIndex) {
            val nsPart = cleaned.substring(0, colonIdx).trim().lowercase(Locale.ROOT)
            val rest = cleaned.substring(colonIdx + 1).trim()
            if (nsPart.isNotEmpty() && nsPart.all { it.isLetterOrDigit() || it == '_' || it == '-' } && rest.isNotEmpty()) {
                return nsPart to rest
            }
        }
        return "" to cleaned
    }

    /**
     * Normalizes a bare tag slug: strips leading `-`, converts `_` and `-` to single space,
     * collapses whitespace, and lowercases.
     */
    fun normalizeBareSlug(raw: String): String {
        val stripped = raw.trim().removePrefix("-").trim()
        if (stripped.isEmpty()) return ""
        return ChineseScriptNormalizer.toSimplified(stripped)
            .replace(separatorRegex, " ")
            .replace(multiSpaceRegex, " ")
            .trim()
            .lowercase(Locale.ROOT)
    }

    fun parseNamespacedKey(raw: String): Pair<String, String> {
        val (ns, bareRaw) = splitNamespace(raw)
        return ns to normalizeBareSlug(bareRaw)
    }

    fun normalizeChineseKey(raw: String): String =
        ChineseScriptNormalizer.toSimplified(raw.trim())
            .replace(multiSpaceRegex, " ")
            .lowercase(Locale.ROOT)

    fun containsCjk(text: String): Boolean = text.any { ch ->
        val code = ch.code
        code in 0x4E00..0x9FFF ||
            code in 0x3400..0x4DBF ||
            code in 0x3040..0x30FF ||
            code in 0xAC00..0xD7AF
    }

    fun singularCandidates(bare: String): List<String> {
        val lastSpace = bare.lastIndexOf(' ')
        val prefix = if (lastSpace >= 0) bare.substring(0, lastSpace + 1) else ""
        val word = if (lastSpace >= 0) bare.substring(lastSpace + 1) else bare
        if (word.length <= 3 || word.endsWith("ss") || word.endsWith("us")) return emptyList()
        val out = ArrayList<String>(2)
        if (word.endsWith("ies") && word.length > 4) {
            out.add(prefix + word.dropLast(3) + "y")
        }
        if ((word.endsWith("ches") || word.endsWith("shes") || word.endsWith("xes") || word.endsWith("zes")) && word.length > 4) {
            out.add(prefix + word.dropLast(2))
        }
        if (word.endsWith("s") && !word.endsWith("is")) {
            out.add(prefix + word.dropLast(1))
        }
        return out
    }

    fun pluralCandidates(bare: String): List<String> {
        val lastSpace = bare.lastIndexOf(' ')
        val prefix = if (lastSpace >= 0) bare.substring(0, lastSpace + 1) else ""
        val word = if (lastSpace >= 0) bare.substring(lastSpace + 1) else bare
        if (word.length <= 2 || word.endsWith("s")) return emptyList()
        val out = ArrayList<String>(2)
        out.add(prefix + word + "s")
        if (word.endsWith("ch") || word.endsWith("sh") || word.endsWith("x") || word.endsWith("z")) {
            out.add(prefix + word + "es")
        }
        return out
    }
}
