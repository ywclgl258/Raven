package com.raven.app.feature.browse

import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.domain.LikeRecommendationEngine
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.model.LikedMedia
import com.raven.app.core.model.LikedTagWeight
import com.raven.app.core.model.LibraryTagPreference
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import org.junit.Assert.assertEquals
import org.junit.Test

class ExploreTastePreferencesTest {
    @Test
    fun `reduced weights change ranking and legacy blocks have no effect`() {
        val original = listOf(weight("blocked", 10.0), weight("reduced", 8.0), weight("default", 6.0))
        val adjustments = mapOf(
            requireNotNull(LikeRecommendationEngine.canonicalTagKey(original[0].tag)) to LibraryTagPreference.BLOCKED,
            requireNotNull(LikeRecommendationEngine.canonicalTagKey(original[1].tag)) to LibraryTagPreference.REDUCED,
        )

        val adjusted = adjustedLibraryTagWeights(original, adjustments)

        assertEquals(listOf("blocked", "default", "reduced"), adjusted.map { it.tag.slug })
        assertEquals(listOf(10.0, 6.0, 4.0), adjusted.map { it.weight })
        assertEquals(original, adjustedLibraryTagWeights(original, emptyMap()))
    }

    @Test
    fun `recommendation taste weights display normalized tag labels`() {
        val likes = listOf(
            LikedMedia(
                siteId = SiteId.NHENTAI,
                mediaId = "1",
                kind = MediaKind.COMIC,
                title = "Liked",
                url = "",
                tags = listOf(
                    TagRef(slug = "inner", label = "#內射"),
                    TagRef(slug = "artist", label = "星愛", namespace = "author"),
                ),
            ),
        )
        val state = buildRecommendationUiState(
            likes = likes,
            recState = RecommendationState(),
            settings = AppSettings(translateTags = true),
            adjustments = emptyMap(),
            visibility = null,
            tagDictionary = TagDictionary(mapOf("inner" to "內射")),
            nowMs = 1L,
        )

        val labels = state.likedTagWeights.associate { it.tag.slug to it.displayLabel }
        assertEquals("内射", labels["inner"])
        assertEquals("星愛", labels["artist"])
    }

    private fun weight(slug: String, weight: Double) = LikedTagWeight(
        tag = TagRef(slug = slug, label = slug),
        weight = weight,
        normalizedWeight = (weight / 10).toFloat(),
        likeCount = 1,
        lastLikedAt = 1L,
    )
}
