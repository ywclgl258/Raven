package com.raven.app.core.common

data class SearchQueryTerms(
    val query: String,
    val excludeTags: List<String>,
)

private const val NEGATIVE_TAG_PREFIX = "\$-tag:"

/** Separates standalone tag exclusions while keeping quoted and hyphenated search text intact. */
fun parseSearchTagExclusions(query: String): SearchQueryTerms {
    if ('-' !in query) return SearchQueryTerms(query, emptyList())
    RustParsers.parseText(10, query) {
        SearchQueryTerms(text(), buildList { while (hasRemaining()) add(text()) })
    }?.let { return it }

    var index = 0
    var retainedStart = 0
    var positiveQuery: StringBuilder? = null
    var excludeTags: MutableList<String>? = null
    while (index < query.length) {
        val separatorStart = index
        while (index < query.length && query[index].isWhitespace()) index++
        if (index == query.length) break
        val tokenStart = index
        val nativeTokenEnd = if (query[tokenStart] == '$') query.indexOf('$', tokenStart + 1) else -1
        val isNativeToken = nativeTokenEnd > tokenStart + 1 &&
            (nativeTokenEnd == query.lastIndex || query[nativeTokenEnd + 1].isWhitespace())
        index = if (isNativeToken) nativeTokenEnd + 1 else searchTokenEnd(query, tokenStart)
        val exclusion = when {
            isNativeToken && query.startsWith(NEGATIVE_TAG_PREFIX, tokenStart, ignoreCase = true) ->
                query.substring(tokenStart + NEGATIVE_TAG_PREFIX.length, nativeTokenEnd)
            query[tokenStart] == '-' -> query.substring(tokenStart + 1, index).removeSurrounding("\"")
            else -> continue
        }.trim()
        val retained = positiveQuery ?: StringBuilder(query.length).also { positiveQuery = it }
        retained.append(query, retainedStart, separatorStart)
        retainedStart = index
        if (exclusion.isNotEmpty()) {
            val tags = excludeTags ?: mutableListOf<String>().also { excludeTags = it }
            tags += exclusion
        }
    }

    val remainingQuery = positiveQuery?.append(query, retainedStart, query.length)?.toString()?.trim() ?: query
    return SearchQueryTerms(remainingQuery, excludeTags.orEmpty())
}

private fun searchTokenEnd(query: String, start: Int): Int {
    var index = start
    var quoted = false
    while (index < query.length) {
        val character = query[index]
        if (!quoted && character.isWhitespace()) break
        if (character == '"') quoted = !quoted
        if (character == '\\') {
            val escaped = query.getOrNull(index + 1)
            if (escaped == '"' || escaped == '\\') index++
        }
        index++
    }
    return index
}
