package com.raven.app.feature.reader

import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.LikedTagWeight
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.TagRef
import com.raven.app.core.database.domain.LikeRecommendationEngine
import com.raven.app.core.database.domain.SimilarWorkQuery
import com.raven.app.core.database.domain.SimilarWorkSignals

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
        return LikeRecommendationEngine.rankSimilarWorks(
            query = SimilarWorkQuery(
                sourceTitle = detail.item.title,
                sourceAuthors = authors,
                sourceTags = detail.allWorkTags(),
                sourceCompositeKey = detail.item.compositeKey,
                sourceMediaId = detail.item.id,
                candidates = candidates,
                limit = 18,
            ),
            signals = SimilarWorkSignals(
                likedTagWeights = inputs.likedTagWeights,
                cachedTagsByKey = cachedTagsByKey,
                tagHintKeysByItem = inputs.tagHintKeysByItem,
                authorCandidateKeys = inputs.authorCandidateKeys,
                titleCandidateKeys = inputs.titleCandidateKeys,
            ),
        )
    }
