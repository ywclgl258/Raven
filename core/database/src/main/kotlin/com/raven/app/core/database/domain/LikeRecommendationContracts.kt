package com.raven.app.core.database.domain

import com.raven.app.core.model.LikedTagWeight
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.TagRef

/** The work to be matched plus the candidate pool it is ranked against. */
data class SimilarWorkQuery(
    val sourceTitle: String,
    val sourceAuthors: Collection<String>,
    val sourceTags: List<TagRef>,
    val sourceCompositeKey: String,
    val sourceMediaId: String,
    val candidates: List<MediaItem>,
    val limit: Int = 18,
)

/** Pre-computed local signals that steer the similar-work ranking. */
data class SimilarWorkSignals(
    val likedTagWeights: List<LikedTagWeight> = emptyList(),
    val cachedTagsByKey: Map<String, List<TagRef>> = emptyMap(),
    val tagHintKeysByItem: Map<String, Set<String>> = emptyMap(),
    val authorCandidateKeys: Set<String> = emptySet(),
    val titleCandidateKeys: Set<String> = emptySet(),
)
