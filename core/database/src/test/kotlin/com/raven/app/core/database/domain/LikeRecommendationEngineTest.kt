package com.raven.app.core.database.domain

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.LikedMedia
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LikeRecommendationEngineTest {

    private val now = 1_750_000_000_000L
    private val dayMs = 86_400_000L

    @Test
    fun `computeTagWeights prioritizes frequent and recent content tags over generic metadata`() {
        val likes = listOf(
            LikedMedia(
                siteId = SiteId.NHENTAI,
                mediaId = "1",
                kind = MediaKind.COMIC,
                title = "Work A",
                url = "https://example.test/1",
                likedAt = now - dayMs,
                tags = listOf(
                    TagRef(label = "chinese", slug = "chinese", namespace = "language"),
                    TagRef(label = "glasses", slug = "glasses", namespace = "tag"),
                    TagRef(label = "alice", slug = "alice", namespace = "character"),
                ),
            ),
            LikedMedia(
                siteId = SiteId.NHENTAI,
                mediaId = "2",
                kind = MediaKind.COMIC,
                title = "Work B",
                url = "https://example.test/2",
                likedAt = now - 2 * dayMs,
                tags = listOf(
                    TagRef(label = "chinese", slug = "chinese", namespace = "language"),
                    TagRef(label = "glasses", slug = "glasses", namespace = "tag"),
                ),
            ),
        )

        val weights = LikeRecommendationEngine.computeTagWeights(likes, nowMs = now)
        assertTrue(weights.isNotEmpty())
        assertEquals("glasses", weights.first().tag.slug)
        val glassesIdx = weights.indexOfFirst { it.tag.slug == "glasses" }
        val chineseIdx = weights.indexOfFirst { it.tag.slug == "chinese" }
        assertTrue("Content tag should outrank generic language tag", glassesIdx < chineseIdx)
    }

    @Test
    fun `rankSimilarWorks strictly orders same author then same title then high weight tags`() {
        val likedWeights = LikeRecommendationEngine.computeTagWeights(
            likes = listOf(
                LikedMedia(
                    siteId = SiteId.NHENTAI,
                    mediaId = "seed",
                    kind = MediaKind.COMIC,
                    title = "Seed",
                    url = "https://example.test/seed",
                    likedAt = now,
                    tags = listOf(TagRef(label = "mecha", slug = "mecha", namespace = "tag")),
                ),
            ),
            nowMs = now,
        )

        val highWeightTagWork = MediaItem(
            siteId = SiteId.NHENTAI,
            id = "tag_hit",
            url = "https://example.test/tag",
            kind = MediaKind.COMIC,
            title = "Unrelated Title",
            author = AuthorRef(id = "other", name = "Other Artist"),
            tags = listOf(TagRef(label = "mecha", slug = "mecha", namespace = "tag")),
        )
        val sameTitleWork = MediaItem(
            siteId = SiteId.NHENTAI,
            id = "title_hit",
            url = "https://example.test/title",
            kind = MediaKind.COMIC,
            title = "[汉化组] Starlight Chronicles 第2话 [Chinese]",
            author = AuthorRef(id = "another", name = "Another Artist"),
            tags = emptyList(),
        )
        val sameAuthorWork = MediaItem(
            siteId = SiteId.NHENTAI,
            id = "author_hit",
            url = "https://example.test/author",
            kind = MediaKind.COMIC,
            title = "Completely Different Story",
            author = AuthorRef(id = "tanaka", name = "Sensei Tanaka"),
            tags = emptyList(),
        )
        val lowTagWork = MediaItem(
            siteId = SiteId.NHENTAI,
            id = "low_hit",
            url = "https://example.test/low",
            kind = MediaKind.COMIC,
            title = "Random Gallery",
            author = AuthorRef(id = "nobody", name = "Nobody"),
            tags = listOf(TagRef(label = "translated", slug = "translated", namespace = "language")),
        )

        val ranked = LikeRecommendationEngine.rankSimilarWorks(
            query = SimilarWorkQuery(
                sourceTitle = "(C108) [Circle] Starlight Chronicles 第1话 [Chinese]",
                sourceAuthors = listOf("Sensei Tanaka"),
                sourceTags = listOf(
                    TagRef(label = "mecha", slug = "mecha", namespace = "tag"),
                    TagRef(label = "translated", slug = "translated", namespace = "language"),
                ),
                sourceCompositeKey = "nhentai:source",
                sourceMediaId = "source",
                candidates = listOf(lowTagWork, highWeightTagWork, sameTitleWork, sameAuthorWork),
            ),
            signals = SimilarWorkSignals(likedTagWeights = likedWeights),
        )

        assertEquals(
            listOf("author_hit", "title_hit", "tag_hit", "low_hit"),
            ranked.map { it.id },
        )
    }

    @Test
    fun `rankSmartRecommendations excludes already liked works and scores by liked tags`() {
        val likes = listOf(
            LikedMedia(
                siteId = SiteId.NHENTAI,
                mediaId = "liked_1",
                kind = MediaKind.COMIC,
                title = "Liked One",
                url = "https://example.test/liked_1",
                authorName = "FavAuthor",
                likedAt = now,
                tags = listOf(
                    TagRef(label = "cyberpunk", slug = "cyberpunk"),
                    TagRef(label = "noir", slug = "noir"),
                ),
            ),
        )
        val weights = LikeRecommendationEngine.computeTagWeights(likes, nowMs = now)
        val candidates = listOf(
            MediaItem(
                siteId = SiteId.NHENTAI,
                id = "liked_1",
                url = "https://example.test/liked_1",
                kind = MediaKind.COMIC,
                title = "Liked One",
                tags = listOf(TagRef(label = "cyberpunk", slug = "cyberpunk")),
            ),
            MediaItem(
                siteId = SiteId.NHENTAI,
                id = "cand_one_tag",
                url = "https://example.test/c1",
                kind = MediaKind.COMIC,
                title = "One Tag",
                tags = listOf(TagRef(label = "noir", slug = "noir")),
            ),
            MediaItem(
                siteId = SiteId.NHENTAI,
                id = "cand_two_tags",
                url = "https://example.test/c2",
                kind = MediaKind.COMIC,
                title = "Two Tags",
                tags = listOf(
                    TagRef(label = "cyberpunk", slug = "cyberpunk"),
                    TagRef(label = "noir", slug = "noir"),
                ),
            ),
        )

        val recs = LikeRecommendationEngine.rankSmartRecommendations(
            likes = likes,
            tagWeights = weights,
            candidates = candidates,
        )
        assertEquals(listOf("cand_two_tags", "cand_one_tag"), recs.map { it.item.id })
        val priority = LikeRecommendationEngine.selectPrioritizedTags(candidates.last().tags, weights)
        assertEquals(listOf("cyberpunk", "noir"), priority.map { it.slug })
        if (RustParsers.available) {
            assertEquals(weights, nativeTagWeights(likes, now, 40))
            assertEquals(priority, nativePriority(candidates.last().tags, weights, 3))
            assertEquals(recs, nativeSmart(likes, weights, candidates, emptyMap(), emptyMap(), 36))
            val query = SimilarWorkQuery("Two Tags", emptyList(), emptyList(), "other:source", "source", candidates)
            assertEquals("cand_two_tags", nativeSimilar(query, SimilarWorkSignals())?.firstOrNull()?.id)
        }
    }

    @Test
    fun `recency decays by true 45-day half life with a 0_1 floor`() {
        val likes = listOf(
            LikedMedia(siteId = SiteId.NHENTAI, mediaId = "1", kind = MediaKind.COMIC, title = "Fresh", url = "", likedAt = now, tags = listOf(TagRef("fresh", "fresh", "tag"))),
            LikedMedia(siteId = SiteId.NHENTAI, mediaId = "2", kind = MediaKind.COMIC, title = "Half", url = "", likedAt = now - 45 * dayMs, tags = listOf(TagRef("half", "half", "tag"))),
            LikedMedia(siteId = SiteId.NHENTAI, mediaId = "3", kind = MediaKind.COMIC, title = "Quarter", url = "", likedAt = now - 90 * dayMs, tags = listOf(TagRef("quarter", "quarter", "tag"))),
            LikedMedia(siteId = SiteId.NHENTAI, mediaId = "4", kind = MediaKind.COMIC, title = "Old", url = "", likedAt = now - 200 * dayMs, tags = listOf(TagRef("old", "old", "tag"))),
        )
        val bySlug = LikeRecommendationEngine.computeTagWeights(likes, nowMs = now, limit = 10).associateBy { it.tag.slug }

        assertEquals(1.0, bySlug.getValue("fresh").weight, 1e-6)
        assertEquals(0.5, bySlug.getValue("half").weight, 1e-6)
        assertEquals(0.25, bySlug.getValue("quarter").weight, 1e-6)
        assertEquals(0.1, bySlug.getValue("old").weight, 1e-6)
    }

    @Test
    fun `identical slugs in different namespace buckets keep separate weights`() {
        val likes = listOf(
            LikedMedia(siteId = SiteId.NHENTAI, mediaId = "1", kind = MediaKind.COMIC, title = "A", url = "", likedAt = now, tags = listOf(TagRef("alice", "Alice", "character"))),
            LikedMedia(siteId = SiteId.NHENTAI, mediaId = "2", kind = MediaKind.COMIC, title = "B", url = "", likedAt = now, tags = listOf(TagRef("alice", "Alice", "tag"))),
        )
        val weights = LikeRecommendationEngine.computeTagWeights(likes, nowMs = now, limit = 10)

        assertEquals(2, weights.size)
        assertEquals(1.25, weights.first { it.tag.namespace == "character" }.weight, 1e-6)
        assertEquals(1.0, weights.first { it.tag.namespace == "tag" }.weight, 1e-6)
        assertEquals(
            LikeRecommendationEngine.scoringTagKey(TagRef("x", namespace = "tag")),
            LikeRecommendationEngine.scoringTagKey(TagRef("x")),
        )
        assertTrue(
            LikeRecommendationEngine.scoringTagKey(TagRef("alice", namespace = "character")) !=
                LikeRecommendationEngine.scoringTagKey(TagRef("alice", namespace = "tag")),
        )
    }

    @Test
    fun `representative uses the most recent like`() {
        val old = TagRef("shared", "Old Long Label Name", "tag")
        val recent = TagRef("shared", "New", "tag")
        val likes = listOf(
            LikedMedia(siteId = SiteId.NHENTAI, mediaId = "1", kind = MediaKind.COMIC, title = "Old", url = "", likedAt = now - 100 * dayMs, tags = listOf(old)),
            LikedMedia(siteId = SiteId.NHENTAI, mediaId = "2", kind = MediaKind.COMIC, title = "New", url = "", likedAt = now, tags = listOf(recent)),
        )
        val weight = LikeRecommendationEngine.computeTagWeights(likes, nowMs = now, limit = 10).single()

        assertEquals("New", weight.tag.label)
        assertEquals(2, weight.likeCount)
    }
}
