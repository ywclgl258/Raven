package com.raven.app.core.sitespi

import com.raven.app.core.model.SiteSectionSpec

/**
 * Shared display-title resolution for feed/search headings and section tabs.
 *
 * Site plugins keep their own section tables; this only removes the repeated lookup/fallback
 * shape so the precedence rules stay identical across adapters.
 */
object FeedTitles {
    /** Title of the [sections] entry whose id matches [section], else [fallback]. */
    fun sectionTitle(
        sections: List<SiteSectionSpec>,
        section: String?,
        fallback: String,
        ignoreCase: Boolean = false,
    ): String {
        if (section == null) return fallback
        return sections.firstOrNull { it.id.equals(section, ignoreCase = ignoreCase) }?.title ?: fallback
    }

    /** Localized category name for a free-form category filter, or the raw category when unknown. */
    fun categoryTitle(category: String?, names: Map<String, String>): String? {
        if (category.isNullOrBlank()) return null
        return names[category.lowercase()] ?: category
    }

    /** Localized name when [section] is a known category slug, else `null` (caller supplies fallback). */
    fun knownSectionTitle(section: String?, names: Map<String, String>): String? {
        if (section == null || section !in names) return null
        return names[section] ?: section
    }
}
