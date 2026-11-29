package com.raven.app.feature.browse

import com.raven.app.core.database.domain.LikeRecommendationEngine
import com.raven.app.core.model.LikedTagWeight
import com.raven.app.core.model.LibraryTagPreference
import com.raven.app.core.model.TagRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExploreTastePreferencesTest {
    @Test
    fun blockedAndReducedTagsChangeRankingAndRemainEditable() {
        val original = listOf(weight("blocked", 10.0), weight("reduced", 8.0), weight("default", 6.0))
        val adjustments = mapOf(
            requireNotNull(LikeRecommendationEngine.canonicalTagKey(original[0].tag)) to LibraryTagPreference.BLOCKED,
            requireNotNull(LikeRecommendationEngine.canonicalTagKey(original[1].tag)) to LibraryTagPreference.REDUCED,
        )

        val adjusted = adjustedLibraryTagWeights(original, adjustments)

        assertEquals(listOf("default", "reduced", "blocked"), adjusted.map { it.tag.slug })
        assertEquals(listOf(6.0, 4.0, 0.0), adjusted.map { it.weight })
        assertTrue(isBlockedLibraryTag(original[0].tag, adjustments))
        assertFalse(isBlockedLibraryTag(original[1].tag, adjustments))
        assertEquals(original, adjustedLibraryTagWeights(original, emptyMap()))
    }

    private fun weight(slug: String, weight: Double) = LikedTagWeight(
        tag = TagRef(slug = slug, label = slug),
        weight = weight,
        normalizedWeight = (weight / 10).toFloat(),
        likeCount = 1,
        lastLikedAt = 1L,
    )
}
