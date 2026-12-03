package com.raven.app.feature.reader

import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.LikedTagWeight
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.TagRef
import com.raven.app.core.database.domain.LikeRecommendationEngine

/** Inputs the ViewModel tracks for similar-work ranking. */
internal data class SimilarRankingInputs(
    val likedTagWeights: List<LikedTagWeight>,
    val tagHintKeysByItem: Map<String, Set<String>>,
    val authorCandidateKeys: Set<String>,
    val titleCandidateKeys: Set<String>,
)

internal fun rankSimilarRelated(
        detail: GalleryDetail,
        candidates: List<MediaItem>,
        cachedTagsByKey: Map<String, List<TagRef>>,
        inputs: SimilarRankingInputs,
    ): List<MediaItem> {
        val authors = buildList {
            detail.authors.mapTo(this) { it.name }
            detail.item.author?.name?.let(::add)
        }
        val sourceTags = detail.tags + detail.characters + detail.categories + detail.item.tags
        return LikeRecommendationEngine.rankSimilarWorks(
            sourceTitle = detail.item.title,
            sourceAuthors = authors,
            sourceTags = sourceTags,
            sourceCompositeKey = detail.item.compositeKey,
            sourceMediaId = detail.item.id,
            candidates = candidates,
            likedTagWeights = inputs.likedTagWeights,
            cachedTagsByKey = cachedTagsByKey,
            tagHintKeysByItem = inputs.tagHintKeysByItem,
            authorCandidateKeys = inputs.authorCandidateKeys,
            titleCandidateKeys = inputs.titleCandidateKeys,
            limit = 18,
        )
    }
