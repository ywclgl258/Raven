package com.raven.app.feature.browse

import com.raven.app.core.common.TagDictionary
import com.raven.app.core.designsystem.component.resolveGridColumns
import com.raven.app.core.designsystem.component.resolveMaxGridColumns
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.ShelfItem

internal const val MAX_AUTO_SKIP_FILTERED_PAGES: Int = 3
internal const val ASPECT_RATIO_CACHE_MAX_ENTRIES: Int = 300
internal const val ASPECT_RATIO_CHANGE_EPSILON: Float = 0.04f

internal fun formatContinueWatchingSubtitle(positionMs: Long, durationMs: Long): String {
    if (durationMs > 0L && durationMs > positionMs) {
        val remainingMs = (durationMs - positionMs).coerceAtLeast(0L)
        val remainingMins = (remainingMs + 30_000L) / 60_000L
        return if (remainingMins <= 0L) "剩余不足 1 分钟" else "剩余 $remainingMins 分钟"
    }
    return com.raven.app.core.designsystem.component.RavenFormatters.formatDurationMs(positionMs)
}

internal fun appendExcludeTagToken(query: String, tag: String = ""): String {
    val cleanTag = tag.trim().removePrefix("-")
    val trimmedEnd = query.trimEnd()
    val token = when {
        cleanTag.isEmpty() -> "-"
        cleanTag.contains(' ') -> "-\"$cleanTag\""
        else -> "-$cleanTag"
    }
    if (trimmedEnd.isEmpty()) return token
    if (cleanTag.isEmpty() && (trimmedEnd.endsWith(" -") || trimmedEnd == "-")) {
        return trimmedEnd
    }
    return "$trimmedEnd $token"
}

/** Updates a bounded masonry aspect-ratio cache, skipping tiny deltas to avoid layout jitter. */
internal fun recordBoundedAspectRatio(
    cache: MutableMap<String, Float>,
    key: String,
    ratio: Float,
    maxEntries: Int = ASPECT_RATIO_CACHE_MAX_ENTRIES,
) {
    if (!ratio.isFinite() || ratio <= 0f) return
    val existing = cache[key]
    if (existing != null && kotlin.math.abs(existing - ratio) < ASPECT_RATIO_CHANGE_EPSILON) return
    if (cache.size >= maxEntries && key !in cache) {
        cache.keys.firstOrNull()?.let { cache.remove(it) }
    }
    cache[key] = ratio
}

private val siteSwitcherColumns = listOf(880 to 5, 680 to 4, 420 to 3)

private fun columnsFor(widthDp: Int, breakpoints: List<Pair<Int, Int>>): Int =
    breakpoints.firstOrNull { widthDp >= it.first }?.second ?: 2

/**
 * Editorial waterfall minimum card width (`162dp`): preserves 2 columns on phones (`320..480dp`)
 * while naturally unlocking 3–4 balanced columns on foldables and tablets.
 */
private const val GALLERY_WATERFALL_MIN_CARD_WIDTH_DP: Int = 162

/**
 * Cinema video waterfall minimum card width (`184dp`): keeps 2 columns on phones (`320..599dp`)
 * while unlocking 3 balanced columns on `608dp+` portrait tablets and 4–5 columns in landscape.
 */
private const val VIDEO_WATERFALL_MIN_CARD_WIDTH_DP: Int = 184

fun computeGalleryGridColumns(widthDp: Int): Int = resolveGridColumns(
    availableWidthDp = widthDp,
    minCardWidthDp = GALLERY_WATERFALL_MIN_CARD_WIDTH_DP,
    maxColumns = resolveMaxGridColumns(widthDp),
)

fun computeVideoGridColumns(widthDp: Int): Int = resolveGridColumns(
    availableWidthDp = widthDp,
    minCardWidthDp = VIDEO_WATERFALL_MIN_CARD_WIDTH_DP,
    maxColumns = resolveMaxGridColumns(widthDp),
)

fun computeSiteSwitcherColumns(widthDp: Int): Int = columnsFor(widthDp, siteSwitcherColumns)

fun MediaItem.toShelfItem(shelfId: String = Shelf.WATCH_LATER_ID): ShelfItem = ShelfItem(
    shelfId = shelfId,
    siteId = siteId,
    mediaId = id,
    url = url,
    kind = kind,
    title = title,
    coverUrl = coverUrl,
    durationSeconds = durationSeconds,
    pageCount = pageCount,
)

fun MediaItem.withLocalizedTags(tagDictionary: TagDictionary, translateTags: Boolean): MediaItem {
    if (!translateTags || tags.isEmpty()) return this
    var changed = false
    val mapped = tags.map { tag ->
        val translated = tagDictionary.translate(tag.slug, tag.namespace)
            ?: tagDictionary.translate(tag.label, tag.namespace)
        if (translated != null && translated != tag.label) {
            changed = true
            tag.copy(label = translated)
        } else {
            tag
        }
    }
    return if (changed) copy(tags = mapped) else this
}

fun List<MediaItem>.withLocalizedTags(tagDictionary: TagDictionary, translateTags: Boolean): List<MediaItem> =
    if (!translateTags || isEmpty()) this else map { it.withLocalizedTags(tagDictionary, translateTags = true) }

fun AdvancedSearchFilters.activeFilterCount(language: ComicLanguage = ComicLanguage.ALL): Int {
    var count = 0
    if (includeTags.isNotEmpty()) count++
    if (excludeTags.isNotEmpty()) count++
    if (!category.isNullOrBlank()) count++
    if (!brand.isNullOrBlank()) count++
    if (year != null) count++
    if (month != null) count++
    if (minDurationMinutes != null || maxDurationMinutes != null) count++
    if (minPages != null || maxPages != null) count++
    val rating = minRating
    if (rating != null && rating > 0) count++
    if (!publishedFrom.isNullOrBlank() || !publishedTo.isNullOrBlank()) count++
    if (language != ComicLanguage.ALL) count++
    return count
}

/** Extracts the trailing token used for live TagDictionary suggestions. */
internal fun extractLastQueryToken(query: String): String {
    if (query.isBlank() || query.endsWith(' ')) return ""
    return query.substringAfterLast(' ').trim()
}

internal fun applySuggestionToken(query: String, slug: String): String {
    val cleanSlug = slug.trim()
    if (cleanSlug.isEmpty()) return query
    // Slugs with whitespace must be quoted, or a leading `-` would bind to the first word only:
    // `-big breasts` parses as positive `breasts` plus exclusion `big`, reversing the intent.
    val rendered = if (cleanSlug.any { it.isWhitespace() }) "\"$cleanSlug\"" else cleanSlug
    val trimmedEnd = query.trimEnd()
    if (trimmedEnd.isEmpty()) return rendered
    val lastSpace = query.lastIndexOf(' ')
    if (lastSpace < 0) return composeTypedToken(query.trimStart(), rendered)
    val head = query.substring(0, lastSpace + 1)
    return head + composeTypedToken(query.substring(lastSpace + 1), rendered)
}

/** Keeps a typed `-` exclusion marker and `namespace:` prefix ahead of the completed slug. */
private fun composeTypedToken(typedTail: String, renderedSlug: String): String {
    val token = typedTail.trimStart()
    if (token.isEmpty()) return renderedSlug
    val exclusion = if (token.startsWith('-')) "-" else ""
    val bare = token.removePrefix("-")
    val colon = bare.indexOf(':')
    val prefix = if (colon > 0) bare.substring(0, colon) else ""
    val namespace = if (prefix.isNotEmpty() && '"' !in prefix) "$prefix:" else ""
    return "$exclusion$namespace$renderedSlug"
}

internal fun mergeUniqueMediaItems(existing: List<MediaItem>, incoming: List<MediaItem>): List<MediaItem> {
    if (existing.isEmpty()) return incoming.distinctBy { it.browseKey }
    if (incoming.isEmpty()) return existing
    val seen = existing.mapTo(HashSet(existing.size + incoming.size)) { it.browseKey }
    val appended = incoming.filter { seen.add(it.browseKey) }
    return if (appended.isEmpty()) existing else existing + appended
}
