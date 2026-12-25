package com.raven.app.core.common

/** One resident suggestion row: namespace, normalized slug and Chinese name. */
data class NativeTagSuggestion(
    val namespace: String,
    val slug: String,
    val localizedName: String,
)

/**
 * Bridge to the resident Rust community tag index (ops 76..=79).
 *
 * The community EhTagTranslation pack carries 40,000+ rows. The native core keeps the
 * normalized index in one process-wide table, so the JVM never holds those rows on the
 * heap. Every call answers null when the native core is missing or the frame is
 * rejected; the caller then falls back to the pure Kotlin layers.
 *
 * The resident index stores Simplified Chinese names, exactly like the reverse index
 * built by op 72, so a Chinese query finds a Traditional entry as well.
 */
object NativeTagDictionary {
    /** Rows per resident load batch; the wire frame stays far below the packet limit. */
    private const val LOAD_BATCH = 1500

    /** Upper bound for one suggestion request. */
    private const val MAX_SUGGESTIONS = 256

    /** Drops every resident row (op 76 sub 0). */
    fun clear(): Boolean = RustParsers.request(76, { int(0) }) { int() } != null

    /**
     * Replaces the resident index with [rows] and returns the resident row count.
     * A row is `(namespace, rawSlug, chineseName)`; the native core normalizes them.
     */
    fun load(rows: List<Triple<String, String, String>>): Int? {
        if (rows.isEmpty()) return if (clear()) 0 else null
        var resident: Int? = null
        rows.chunked(LOAD_BATCH).forEachIndexed { index, batch ->
            val result = RustParsers.request(76, {
                int(if (index == 0) 1 else 2)
                int(batch.size)
                batch.forEach { (namespace, slug, name) ->
                    text(namespace)
                    text(ChineseScriptNormalizer.toSimplified(slug))
                    text(ChineseScriptNormalizer.toSimplified(name))
                }
            }) { int() }
            if (result == null) {
                clear()
                return null
            }
            resident = result
        }
        return resident
    }

    /** Translates `(namespace, rawSlug)` pairs; the answer list matches the request order. */
    fun translate(queries: List<Pair<String, String>>): List<String?>? {
        if (queries.isEmpty()) return emptyList()
        return RustParsers.request(77, {
            int(queries.size)
            queries.forEach { (namespace, slug) ->
                text(namespace)
                text(ChineseScriptNormalizer.toSimplified(slug))
            }
        }) {
            val count = count(Int.SIZE_BYTES)
            buildList(count) {
                repeat(count) {
                    if (flag()) add(text()) else add(null)
                }
            }
        }
    }

    /** Prefix suggestions ranked `EXACT > SLUG_PREFIX > ZH_PREFIX > CONTAINS`. */
    fun suggest(rawQuery: String, limit: Int): List<NativeTagSuggestion>? {
        if (limit <= 0) return emptyList()
        return RustParsers.request(78, {
            text(ChineseScriptNormalizer.toSimplified(rawQuery))
            int(limit.coerceAtMost(MAX_SUGGESTIONS))
        }) {
            val count = count(3 * Int.SIZE_BYTES)
            buildList(count) {
                repeat(count) {
                    val namespace = text()
                    val slug = text()
                    add(NativeTagSuggestion(namespace, slug, text()))
                }
            }
        }
    }

    /** Resident row count (op 79 sub 0). */
    fun size(): Int? = RustParsers.request(79, { int(0) }) { int() }

    /** Canonical English slugs for a Chinese term (op 79 sub 1). */
    fun canonicalEnglishSlugs(term: String): List<String>? =
        RustParsers.request(79, {
            int(1)
            text(ChineseScriptNormalizer.toSimplified(term))
        }) {
            val count = count(Int.SIZE_BYTES)
            buildList(count) { repeat(count) { add(text()) } }
        }
}
