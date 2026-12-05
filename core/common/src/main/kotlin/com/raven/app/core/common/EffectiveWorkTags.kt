package com.raven.app.core.common

import com.raven.app.core.model.TagRef
import java.util.Locale

/**
 * Effective tag rules shared by the favorites library and search:
 * - Author tags live in a dedicated namespace (`author` / `artist`).
 * - A user override for a work's author always supersedes the site-provided default.
 * - Tag grouping excludes author tags so authors don't double as generic tags.
 */
object EffectiveWorkTags {
    val AUTHOR_NAMESPACES: Set<String> = setOf("author", "artist")

    fun isAuthorTag(tag: TagRef): Boolean =
        tag.namespace.trim().lowercase(Locale.ROOT) in AUTHOR_NAMESPACES

    /** Override wins when non-empty; otherwise fall back to the site-provided authors. */
    fun effectiveAuthorTags(
        siteAuthors: List<TagRef>,
        override: List<TagRef>?,
    ): List<TagRef> = (override?.takeIf { it.isNotEmpty() } ?: siteAuthors).map(::normalizeAuthor)

    /** Tags used for tag-based grouping (author tags excluded). */
    fun tagGroupTags(cachedTags: List<TagRef>): List<TagRef> = cachedTags.filterNot(::isAuthorTag)

    /** All tags a work should match in local search: non-author tags + effective authors. */
    fun searchableTags(cachedTags: List<TagRef>, effectiveAuthors: List<TagRef>): List<TagRef> =
        tagGroupTags(cachedTags) + effectiveAuthors

    private fun normalizeAuthor(tag: TagRef): TagRef =
        tag.copy(namespace = "author", label = tag.label.ifBlank { tag.slug })
}
