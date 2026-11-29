package com.raven.app.core.model

import kotlinx.serialization.Serializable

/**
 * Per-tag taste adjustment applied on-device by the端侧口味画像 (Explore recommendations).
 * Stored as the enum name string in the `library_taste` DataStore.
 */
enum class LibraryTagPreference(val multiplier: Double) {
    DEFAULT(1.0),
    REDUCED(0.5),
    BLOCKED(0.0),
}

/** A single like-derived tag weight, translated and preference-annotated for display. */
data class WeightedTagDisplay(
    val tag: TagRef,
    val displayLabel: String,
    val normalizedWeight: Float,
    val likeCount: Int,
    val preference: LibraryTagPreference = LibraryTagPreference.DEFAULT,
)

/** One ranked smart-recommendation result card. */
data class SmartRecommendationCard(
    val item: MediaItem,
    val siteLabel: String,
    val reason: String,
    val matchedTags: List<String>,
    val score: Double,
)

@Serializable
data class SmartShelfFilterSpec(
    val includeTags: List<String> = emptyList(),
    val excludeTags: List<String> = emptyList(),
    val siteIds: List<String> = emptyList(),
    val mediaKinds: List<String> = emptyList(),
    val offlineOnly: Boolean = false,
    /** `UNFINISHED` / `COMPLETED` / 空 = 不过滤。 */
    val completedState: String = "",
    val updatedWithinDays: Int = 0,
) {
    val isEmpty: Boolean
        get() = includeTags.isEmpty() && excludeTags.isEmpty() && siteIds.isEmpty() &&
            mediaKinds.isEmpty() && !offlineOnly && completedState.isBlank() && updatedWithinDays <= 0
}
