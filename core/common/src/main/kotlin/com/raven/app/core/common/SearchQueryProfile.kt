package com.raven.app.core.common

/**
 * Declared search backend character traits used by the generic fuzzy fallback rewriter.
 * Lives in `:core:common` so `:core:site-spi` can expose it without a dependency cycle.
 */
enum class SearchScriptHint { MIXED, ENGLISH_DOMINANT, ZH_HANS, ZH_HANT, JAPANESE }

/** Opt-in profile; plugins that do not declare it are never rewritten automatically. */
data class SearchQueryProfile(
    val enabled: Boolean = false,
    val scriptHint: SearchScriptHint = SearchScriptHint.MIXED,
    val strictAllTermsAnd: Boolean = false,
)
