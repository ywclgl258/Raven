package com.raven.app.core.database.domain

import com.raven.app.core.model.LikedMedia
import com.raven.app.core.model.LikedTagWeight
import com.raven.app.core.model.TagRef
import java.util.Locale
import kotlin.math.exp
import kotlin.math.ln

internal const val RECENCY_HALF_LIFE_DAYS: Double = 45.0
internal const val MILLIS_PER_DAY: Double = 86_400_000.0
internal const val MIN_RECENCY_FACTOR: Double = 0.1
private val LN_2: Double = ln(2.0)

internal val LOW_SIGNAL_NAMESPACES: Set<String> = setOf(
    "language",
    "lang",
    "category",
    "reclass",
    "rows",
)

internal val LOW_SIGNAL_SLUGS: Set<String> = setOf(
    "translated",
    "chinese",
    "japanese",
    "english",
    "korean",
    "rewrite",
    "speechless",
    "textless",
    "uncensored",
    "full color",
    "full_color",
    "mosaic censorship",
    "mosaic_censorship",
    "doujinshi",
    "manga",
)

internal val BRACKET_NOISE_REGEX = Regex("""\[[^\]]*\]|\([^)]*\)|【[^】]*】|（[^）]*）""")
internal val CHAPTER_NOISE_REGEX = Regex(
    """(?i)(?:第\s*\d+\s*[话話章卷集回部期]|(?:ch|chapter|ep|episode|vol|volume|part)\.?\s*\d+|\b\d+\s*[p页頁]\b)""",
)
internal val NON_WORD_REGEX = Regex("""[^\p{L}\p{N}]+""")
internal val TITLE_SEPARATORS_REGEX = Regex("""[|｜/／\-—–_:：]+""")
internal val WHITESPACE_RUN_REGEX = Regex("""\s+""")

internal fun computeTagWeightsInternal(
    likes: List<LikedMedia>,
    nowMs: Long,
    limit: Int,
): List<LikedTagWeight> {
    if (likes.isEmpty()) return emptyList()
    nativeTagWeights(likes, nowMs, limit)?.let { return it }

    data class Accumulator(
        var representative: TagRef,
        var weight: Double = 0.0,
        var count: Int = 0,
        var lastLikedAt: Long = 0L,
    )

    val byKey = LinkedHashMap<String, Accumulator>()
    for (like in likes) {
        val ageDays = ((nowMs - like.likedAt).coerceAtLeast(0L)).toDouble() / MILLIS_PER_DAY
        val recency = exp(-LN_2 * ageDays / RECENCY_HALF_LIFE_DAYS).coerceIn(MIN_RECENCY_FACTOR, 1.0)
        val seenInWork = HashSet<String>()
        for (tag in like.tags) {
            val key = LikeRecommendationEngine.scoringTagKey(tag) ?: continue
            if (!seenInWork.add(key)) continue
            val baseWeight = tagSignalMultiplier(tag)
            val contribution = baseWeight * recency
            val acc = byKey.getOrPut(key) { Accumulator(representative = tag) }
            acc.weight += contribution
            acc.count += 1
            if (like.likedAt > acc.lastLikedAt) {
                acc.lastLikedAt = like.likedAt
                acc.representative = tag
            } else if (like.likedAt == acc.lastLikedAt && tag.label.length > acc.representative.label.length) {
                acc.representative = tag
            }
        }
    }

    if (byKey.isEmpty()) return emptyList()
    val sorted = byKey.values
        .sortedWith(
            compareByDescending<Accumulator> { it.weight }
                .thenByDescending { it.count }
                .thenByDescending { it.lastLikedAt },
        )
        .take(limit)
    val maxWeight = sorted.firstOrNull()?.weight?.takeIf { it > 0.0 } ?: 1.0
    return sorted.map { acc ->
        LikedTagWeight(
            tag = acc.representative,
            weight = acc.weight,
            normalizedWeight = (acc.weight / maxWeight).toFloat().coerceIn(0f, 1f),
            likeCount = acc.count,
            lastLikedAt = acc.lastLikedAt,
        )
    }
}

internal fun tagSignalMultiplier(tag: TagRef): Double {
    val ns = tag.namespace.trim().lowercase(Locale.ROOT)
    val slug = LikeRecommendationEngine.canonicalTagKey(tag).orEmpty()
    if (ns in LOW_SIGNAL_NAMESPACES || slug in LOW_SIGNAL_SLUGS) return 0.22
    return when (ns) {
        "artist", "author", "group", "circle" -> 1.35
        "character", "parody", "series" -> 1.25
        "female", "male", "tag", "" -> 1.0
        else -> 0.85
    }
}

internal fun normalizeToken(raw: String): String =
    NON_WORD_REGEX.replace(raw.trim().lowercase(Locale.ROOT), "")

internal fun normalizeTitleForSimilarity(raw: String): String {
    val core = LikeRecommendationEngine.extractCoreTitleQuery(raw).lowercase(Locale.ROOT)
    return NON_WORD_REGEX.replace(core, " ").trim()
}

internal fun titleTokens(normalized: String): Set<String> {
    if (normalized.isBlank()) return emptySet()
    val words = normalized.split(' ').filter { it.length >= 2 }.toMutableSet()
    // Add CJK bigrams so Chinese/Japanese titles without spaces match reliably.
    val compact = normalized.replace(" ", "")
    if (compact.length >= 2) {
        for (i in 0 until compact.length - 1) {
            val c1 = compact[i]
            val c2 = compact[i + 1]
            if (!c1.isLetterOrDigit() || c1.code > 127 || c2.code > 127) {
                words.add("$c1$c2")
            }
        }
    }
    return words
}

internal fun computeTitleSimilarity(
    sourceNorm: String,
    sourceTokens: Set<String>,
    targetNorm: String,
    targetTokens: Set<String>,
): Double {
    if (sourceNorm.length < 2 || targetNorm.length < 2) return 0.0
    val sourceCompact = sourceNorm.replace(" ", "")
    val targetCompact = targetNorm.replace(" ", "")
    if (sourceCompact == targetCompact) return 1.0
    if (sourceCompact.length >= 3 && targetCompact.contains(sourceCompact)) return 0.85
    if (targetCompact.length >= 3 && sourceCompact.contains(targetCompact)) return 0.80
    if (sourceTokens.isEmpty() || targetTokens.isEmpty()) return 0.0
    val intersection = sourceTokens.count { it in targetTokens }
    if (intersection == 0) return 0.0
    val union = sourceTokens.size + targetTokens.size - intersection
    return if (union <= 0) 0.0 else intersection.toDouble() / union.toDouble()
}
