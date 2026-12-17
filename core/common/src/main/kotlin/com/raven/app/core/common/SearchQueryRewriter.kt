package com.raven.app.core.common

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SearchScope
import java.util.Locale

/** One rewritten candidate request plus the user-visible label of what changed. */
data class SearchQueryCandidate(
    val request: FeedRequest,
    val label: String,
)

/**
 * Pure-JVM generic query rewrite rules for the layer-1 fuzzy fallback (no network IO).
 * Order: dictionary Chinese -> English tag, simplified <-> traditional script, noise strip,
 * core-term relaxation. The scheduler applies the per-mode budget.
 */
object SearchQueryRewriter {
    private val WHITESPACE = Regex("\\s+")
    // Native DSL tokens: "$-tag:x$" pairs and bare "$tag:x" forms used by audio/novel backends.
    private val NATIVE_TOKEN = Regex("\\$[^$\\s]+\\$?")
    private val QUOTED = Regex("\"[^\"]*\"")
    private val BRACKET_GROUP = Regex("\\[[^\\]]*\\]|\\([^)]*\\)|【[^】]*】|〔[^〕]*〕")
    private val PUNCTUATION = Regex("[\\p{Punct}，。、；：！？“”‘’·]+")
    private val STOPWORDS = setOf("的", "了", "和", "与", "在", "是", "a", "an", "the", "of", "and")
    private val TAG_SCOPES = setOf(SearchScope.ALL, SearchScope.TAG)
    private const val MAX_CANDIDATES = 6
    private const val PLACEHOLDER_START = "\u0001"
    private const val PLACEHOLDER_END = "\u0002"

    /** Ordered, de-duplicated candidates that differ from the original request query. */
    fun candidates(request: FeedRequest, profile: SearchQueryProfile, dictionary: TagDictionary): List<SearchQueryCandidate> {
        if (!profile.enabled) return emptyList()
        val query = request.query?.trim().orEmpty()
        if (query.isEmpty()) return emptyList()

        val out = mutableListOf<SearchQueryCandidate>()
        val seen = LinkedHashSet<String>().apply { add(query) }
        fun offer(rewritten: String, label: String) {
            val candidate = rewritten.trim()
            if (candidate.isEmpty() || !seen.add(candidate)) return
            out += SearchQueryCandidate(request.copy(query = candidate), label)
        }

        // 1. Simp <-> traditional script variant in the direction the backend expects.
        scriptVariant(query, profile.scriptHint)?.let { offer(it, scriptLabel(profile.scriptHint)) }
        // 2. Chinese -> canonical English tags (tag-shaped scopes only; AUTHOR/CHARACTER untouched).
        if (request.scope in TAG_SCOPES && profile.scriptHint != SearchScriptHint.ZH_HANT) {
            dictionaryEnglish(query, dictionary, request.scope, profile.scriptHint)?.let { offer(it, "英文标签") }
        }
        // 3. ASCII word-form drift (stocking -> stockings) resolved through the dictionary synonyms.
        if (request.scope in TAG_SCOPES && profile.scriptHint != SearchScriptHint.ZH_HANT) {
            synonymSlug(query, dictionary)?.let { offer(it, "标签规范词") }
        }
        // 3. Noise strip + core-term relaxation for strict AND backends.
        if (profile.strictAllTermsAnd) {
            val stripped = stripNoise(query)
            if (stripped.isNotEmpty() && stripped != query) {
                offer(stripped, "精简检索词")
                scriptVariant(stripped, profile.scriptHint)?.let { offer(it, "精简" + scriptLabel(profile.scriptHint)) }
            }
            coreTerm(stripped.ifEmpty { query })?.let { offer(it, "核心词") }
        }
        return out.take(MAX_CANDIDATES)
    }

    private fun scriptLabel(hint: SearchScriptHint): String = when (hint) {
        SearchScriptHint.ZH_HANS -> "简体词"
        SearchScriptHint.ZH_HANT -> "繁体词"
        else -> "简繁变体"
    }

    private fun scriptVariant(query: String, hint: SearchScriptHint): String? {
        // MIXED produces nothing: we only target backends that declare a single script.
        val converted = when (hint) {
            SearchScriptHint.ZH_HANS -> ChineseScriptNormalizer.toSimplified(query)
            SearchScriptHint.ZH_HANT -> ChineseScriptNormalizer.toTraditional(query)
            else -> return null
        }
        return converted.takeIf { it.isNotBlank() && it != query }
    }

    /** Whole-phrase dictionary hit first, then per-token translation joined with spaces. */
    private fun dictionaryEnglish(query: String, dictionary: TagDictionary, scope: SearchScope, hint: SearchScriptHint): String? {
        val bare = query.trim()
        val whole = dictionary.canonicalEnglishSlugs(bare).firstOrNull()
        if (whole != null && !TagSlugNormalizer.containsCjk(whole)) {
            return finishTag(whole, scope, hint)
        }
        val tokens = bare.split(WHITESPACE).filter(String::isNotBlank)
        if (tokens.size < 2) return null
        val translated = tokens.map { token ->
            val candidate = dictionary.canonicalEnglishSlugs(token).firstOrNull()
            if (candidate != null && !TagSlugNormalizer.containsCjk(candidate)) candidate else token
        }
        if (translated == tokens) return null
        val joined = translated.joinToString(" ")
        return if (TagSlugNormalizer.containsCjk(joined)) null else finishTag(joined, scope, hint)
    }

    /** Canonical English slug for an ASCII query whose word form differs from the dictionary form. */
    private fun synonymSlug(query: String, dictionary: TagDictionary): String? {
        val bare = query.trim()
        if (bare.isEmpty() || TagSlugNormalizer.containsCjk(bare)) return null
        if (bare.contains(' ')) return null
        val canonical = dictionary.canonicalEnglishSlugs(bare).firstOrNull()
        if (canonical != null && canonical != bare) return null
        return dictionary.expandSynonyms(bare)
            .asSequence()
            .map { it.substringAfter(':') }
            .firstOrNull { it.isNotBlank() && it != bare && !TagSlugNormalizer.containsCjk(it) && !it.contains(' ') }
    }

    /** Strip EH namespace for plain tag backends; slugs use underscores on English-dominant sites. */
    private fun finishTag(slug: String, scope: SearchScope, hint: SearchScriptHint): String {
        val bare = if (':' in slug) slug.substringAfter(':') else slug
        val cleaned = bare.trim().replace(WHITESPACE, " ")
        return if (hint == SearchScriptHint.ENGLISH_DOMINANT && scope == SearchScope.TAG) {
            cleaned.replace(' ', '_')
        } else {
            cleaned
        }
    }

    /** Removes bracketed modifier groups, quoted phrases and punctuation; DSL/quoted tokens keep their original position. */
    fun stripNoise(query: String): String {
        val masked = maskProtected(query)
        // Non-native tokens such as [C104] fill bracket groups so the bracket group regex does not swallow them.
        var text = masked.text.replace(BRACKET_GROUP, " ").replace(PUNCTUATION, " ")
        for ((index, token) in masked.tokens.withIndex()) {
            text = text.replace(PLACEHOLDER_START + index + PLACEHOLDER_END, token)
        }
        return text.replace(WHITESPACE, " ").trim()
    }

    /**
     * Longest non-stopword token for strict-AND relaxation. Protected phrases and DSL tokens are
     * masked out first, so a quoted phrase is never split into fragments.
     */
    fun coreTerm(query: String): String? {
        val masked = maskProtected(query)
        val tokens = masked.text.split(WHITESPACE).map { it.trim() }.filter { it.isNotEmpty() }
        if (tokens.size < 2) return null
        val core = tokens
            .filterNot { it.isProtectedPlaceholder() }
            .filterNot { it.lowercase(Locale.ROOT) in STOPWORDS }
            .maxByOrNull { it.length } ?: return null
        if (core.isProtectedPlaceholder()) return null
        return core.takeIf { it != query }
    }

    /** Replaces protected ranges with placeholders so they survive whitespace splitting intact. */
    private fun maskProtected(query: String): MaskedQuery {
        val protected = NATIVE_TOKEN.findAll(query).map { it.range } + QUOTED.findAll(query).map { it.range }
        val builder = StringBuilder()
        val tokens = mutableListOf<String>()
        var cursor = 0
        for (range in protected.sortedBy { it.first }) {
            if (range.first < cursor) continue
            builder.append(query, cursor, range.first)
            tokens += query.substring(range.first, range.last + 1)
            builder.append(PLACEHOLDER_START).append(tokens.lastIndex).append(PLACEHOLDER_END)
            cursor = range.last + 1
        }
        builder.append(query, cursor, query.length)
        return MaskedQuery(builder.toString(), tokens)
    }

    private fun String.isProtectedPlaceholder(): Boolean =
        startsWith(PLACEHOLDER_START) && endsWith(PLACEHOLDER_END)

    private class MaskedQuery(val text: String, val tokens: List<String>)
}
