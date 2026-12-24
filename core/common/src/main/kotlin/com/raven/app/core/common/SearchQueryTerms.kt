package com.raven.app.core.common

data class SearchQueryTerms(
    val query: String,
    val excludeTags: List<String>,
)

/** Separates standalone tag exclusions while keeping quoted and hyphenated search text intact. */
fun parseSearchTagExclusions(query: String): SearchQueryTerms {
    if ('-' !in query) return SearchQueryTerms(query, emptyList())
    return checkNotNull(
        RustParsers.parseText(10, query) {
            SearchQueryTerms(text(), buildList { while (hasRemaining()) add(text()) })
        },
    ) { "Rust search tag exclusion parser (op 10) unavailable" }
}
