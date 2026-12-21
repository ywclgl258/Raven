package com.raven.app.core.database.domain

import com.raven.app.core.common.RustParsers
import com.raven.app.core.database.domain.LikeRecommendationEngine.RankedRecommendation
import com.raven.app.core.model.LikedMedia
import com.raven.app.core.model.LikedTagWeight
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.TagRef

private fun RustParsers.Packet.tags(values: List<TagRef>) {
    int(values.size)
    values.forEach {
        text(it.namespace)
        text(it.slug)
        text(it.label)
    }
}

internal fun nativeTagWeights(likes: List<LikedMedia>, nowMs: Long, limit: Int): List<LikedTagWeight>? =
    RustParsers.request(24, {
        int(limit)
        long(nowMs)
        strings(LOW_SIGNAL_SLUGS)
        int(likes.size)
        likes.forEach {
            long(it.likedAt)
            tags(it.tags)
        }
    }) {
        buildList {
            while (hasRemaining()) {
                val source = likes[int().also { require(it in likes.indices) }].tags
                val tag = source[int().also { require(it in source.indices) }]
                add(LikedTagWeight(
                    tag = tag,
                    weight = Double.fromBits(long()).also { require(it.isFinite() && it > 0.0) },
                    normalizedWeight = Float.fromBits(int()).also { require(it in 0f..1f) },
                    likeCount = int().also { require(it in 1..likes.size) },
                    lastLikedAt = long(),
                ))
            }
        }
    }

internal fun nativePriority(
    sourceTags: List<TagRef>,
    liked: List<LikedTagWeight>,
    limit: Int,
): List<TagRef>? = RustParsers.request(25, {
    int(limit)
    strings(LOW_SIGNAL_SLUGS)
    weights(liked)
    tags(sourceTags)
}) { indices(sourceTags.size).map(sourceTags::get) }

private fun RustParsers.Packet.weights(values: List<LikedTagWeight>) {
    int(values.size)
    values.forEach {
        text(LikeRecommendationEngine.scoringTagKey(it.tag).orEmpty())
        long(it.weight.toBits())
        text(it.tag.label.ifBlank { it.tag.slug })
    }
}

private fun RustParsers.Packet.candidates(
    items: List<MediaItem>,
    cached: Map<String, List<TagRef>>,
    hints: Map<String, Set<String>>,
    signals: SimilarWorkSignals? = null,
) {
    int(items.size)
    items.forEach { item ->
        val key = item.compositeKey
        text(key)
        if (signals != null) text(item.title)
        text(item.author?.name.orEmpty())
        val tags = item.tags + cached[key].orEmpty()
        strings(tags.mapNotNull(LikeRecommendationEngine::scoringTagKey) + hints[key].orEmpty())
        if (signals != null) {
            int(if (key in signals.authorCandidateKeys) 1 else 0)
            int(if (key in signals.titleCandidateKeys) 1 else 0)
        }
    }
}

internal fun nativeSimilar(query: SimilarWorkQuery, signals: SimilarWorkSignals): List<MediaItem>? =
    RustParsers.request(23, {
        int(query.limit)
        text(query.sourceCompositeKey)
        text(query.sourceMediaId)
        text(query.sourceTitle)
        strings(query.sourceAuthors)
        strings(query.sourceTags.mapNotNull(LikeRecommendationEngine::scoringTagKey))
        strings(LOW_SIGNAL_SLUGS)
        weights(signals.likedTagWeights)
        candidates(query.candidates, signals.cachedTagsByKey, signals.tagHintKeysByItem, signals)
    }) { indices(query.candidates.size).map(query.candidates::get) }

internal fun nativeSmart(
    likes: List<LikedMedia>,
    tagWeights: List<LikedTagWeight>,
    items: List<MediaItem>,
    hints: Map<String, Set<String>>,
    cached: Map<String, List<TagRef>>,
    limit: Int,
): List<RankedRecommendation>? = RustParsers.request(22, {
    int(limit)
    int(likes.size)
    likes.forEach {
        text(it.compositeKey)
        text(it.authorName)
    }
    weights(tagWeights)
    candidates(items, cached, hints)
}) {
    buildList {
        while (hasRemaining()) {
            val item = items[int().also { require(it in items.indices) }]
            val score = Double.fromBits(long()).also { require(it.isFinite()) }
            val author = int() == 1
            val labels = List(int().also { require(it in 0..3) }) { text() }
            add(rankedRecommendation(item, score, author, labels))
        }
    }
}
