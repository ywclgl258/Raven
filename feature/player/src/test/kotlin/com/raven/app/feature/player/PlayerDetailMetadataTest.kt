package com.raven.app.feature.player

import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoDetail
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 详情页元数据纯函数层的真实单测（DESIGN_SYSTEM v3.2 §8.2 信息密度预算）。
 *
 * 元数据组装已从 Composable 下沉到 [buildVideoDetailMetadata] / [buildAudioWorkMetadata]，
 * 因此这里可以直接断言胶囊语义色、紧凑文本段与预算上限。
 */
class PlayerDetailMetadataTest {

    // ------------------------------------------------------------------ fixtures

    private fun mediaItem(
        id: String = "media-1",
        durationSeconds: Int? = null,
        views: Long? = null,
        likes: Long? = null,
        rating: Float? = null,
        dateLabel: String? = null,
        author: AuthorRef? = null,
    ) = MediaItem(
        siteId = SiteId("example.com"),
        id = id,
        url = "https://example.com/media/$id",
        kind = MediaKind.VIDEO,
        title = "标题 $id",
        durationSeconds = durationSeconds,
        views = views,
        likes = likes,
        rating = rating,
        dateLabel = dateLabel,
        author = author,
    )

    private fun playerState(
        siteDisplayName: String = "",
        detail: VideoDetail? = null,
        isOffline: Boolean = false,
        isLocal: Boolean = false,
        durationMs: Long = 0L,
    ) = PlayerUiState(
        local = PlayerLocalUiState(siteDisplayName = siteDisplayName, detail = detail),
        isOffline = isOffline,
        isLocal = isLocal,
        durationMs = durationMs,
    )

    private fun audioState(
        detail: VideoDetail? = null,
        tracks: List<AudioTrackEntry> = emptyList(),
    ) = AudioWorkUiState(
        route = RavenRoute.AudioWork(
            siteId = "example.com",
            mediaId = "media-1",
            url = "https://example.com/media/media-1",
        ),
        detail = detail,
        tracks = tracks,
    )

    // ------------------------------------------------------------------ video detail

    @Test
    fun videoMetadataIsEmptyWithoutDetail() {
        val metadata = buildVideoDetailMetadata(playerState())
        assertTrue(metadata.pills.isEmpty())
        assertTrue(metadata.details.isEmpty())
    }

    @Test
    fun videoMetadataMarksOfflineAndLocalSiteAsSuccess() {
        val detail = VideoDetail(item = mediaItem())
        val offline = buildVideoDetailMetadata(playerState(siteDisplayName = "站点", detail = detail, isOffline = true))
        val local = buildVideoDetailMetadata(playerState(siteDisplayName = "站点", detail = detail, isLocal = true))
        val online = buildVideoDetailMetadata(playerState(siteDisplayName = "站点", detail = detail))

        assertEquals(RavenStatusTone.SUCCESS, offline.pills.single().tone)
        assertEquals(RavenStatusTone.SUCCESS, local.pills.single().tone)
        assertEquals(RavenStatusTone.NEUTRAL, online.pills.single().tone)
    }

    @Test
    fun videoMetadataSkipsBlankSiteName() {
        val metadata = buildVideoDetailMetadata(playerState(siteDisplayName = "  ", detail = VideoDetail(item = mediaItem())))
        assertTrue(metadata.pills.isEmpty())
    }

    @Test
    fun videoMetadataFlagsPreviewOnlyAsWarning() {
        val detail = VideoDetail(item = mediaItem(), isPreviewOnly = true)
        val metadata = buildVideoDetailMetadata(playerState(detail = detail))
        val preview = metadata.pills.single { it.text == "试看预览" }
        assertEquals(RavenStatusTone.WARNING, preview.tone)
    }

    @Test
    fun videoMetadataRendersLikesAsCapsuleAndViewsAsCompactText() {
        val detail = VideoDetail(item = mediaItem(views = 120, likes = 42))
        val metadata = buildVideoDetailMetadata(playerState(detail = detail))

        assertEquals(listOf("42 赞"), metadata.pills.map { it.text })
        assertTrue(metadata.pills.single().tabular)
        assertEquals(listOf("120 次观看"), metadata.details)
    }

    @Test
    fun videoMetadataUsesItemDurationFirst() {
        val detail = VideoDetail(item = mediaItem(durationSeconds = 65))
        val metadata = buildVideoDetailMetadata(playerState(detail = detail, durationMs = 125_000L))
        assertEquals(listOf("01:05"), metadata.details)
    }

    @Test
    fun videoMetadataFallsBackToSessionDuration() {
        val detail = VideoDetail(item = mediaItem())
        val metadata = buildVideoDetailMetadata(playerState(detail = detail, durationMs = 125_000L))
        assertEquals(listOf("02:05"), metadata.details)
    }

    @Test
    fun videoMetadataKeepsDateLabel() {
        val detail = VideoDetail(item = mediaItem(dateLabel = "2026-01-02"))
        val metadata = buildVideoDetailMetadata(playerState(detail = detail))
        assertEquals(listOf("2026-01-02"), metadata.details)
    }

    // ------------------------------------------------------------------ audio detail

    @Test
    fun audioMetadataIsEmptyWithoutDetailOrTracks() {
        val metadata = buildAudioWorkMetadata(audioState())
        assertTrue(metadata.pills.isEmpty())
        assertTrue(metadata.details.isEmpty())
    }

    @Test
    fun audioMetadataBuildsWorkCodeRatingAndTrackCapsules() {
        val ui = audioState(
            detail = VideoDetail(item = mediaItem(id = "RJ-001", rating = 4.256f)),
            tracks = listOf(
                AudioTrackEntry(index = 0, title = "第一轨", folder = null, quality = "128k"),
                AudioTrackEntry(index = 1, title = "第二轨", folder = null, quality = "128k"),
            ),
        )
        val metadata = buildAudioWorkMetadata(ui)

        assertEquals(listOf("RJ-001", "评分 4.26", "2 轨"), metadata.pills.map { it.text })
        assertEquals(RavenStatusTone.NEUTRAL, metadata.pills[0].tone)
        assertEquals(RavenStatusTone.WARNING, metadata.pills[1].tone)
        assertEquals(RavenStatusTone.NEUTRAL, metadata.pills[2].tone)
    }

    @Test
    fun audioMetadataSkipsNonPositiveRatingAndBlankWorkCode() {
        val ui = audioState(detail = VideoDetail(item = mediaItem(id = " ", rating = 0f)))
        val metadata = buildAudioWorkMetadata(ui)
        assertTrue(metadata.pills.isEmpty())
    }

    @Test
    fun audioMetadataRendersDurationListenCountAndDate() {
        val ui = audioState(detail = VideoDetail(item = mediaItem(durationSeconds = 65, views = 120, dateLabel = "2026-01-02")))
        val metadata = buildAudioWorkMetadata(ui)
        assertEquals(listOf("01:05", "120 收听", "2026-01-02"), metadata.details)
    }

    // ------------------------------------------------------------------ creators

    @Test
    fun resolveCreatorNamesExcludesCircleAndDuplicateVoiceActors() {
        val detail = VideoDetail(
            item = mediaItem(author = AuthorRef(id = "c1", name = "社团")),
            authors = listOf(
                AuthorRef(id = "a1", name = " 声优甲 "),
                AuthorRef(id = "a2", name = "声优甲"),
                AuthorRef(id = "a3", name = "社团"),
                AuthorRef(id = "a4", name = " "),
            ),
        )
        val creators = resolveCreatorNames(detail)

        assertEquals("社团", creators.circle)
        assertEquals(listOf("声优甲"), creators.voiceActors)
    }

    @Test
    fun resolveCreatorNamesHandlesMissingDetail() {
        val creators = resolveCreatorNames(null)
        assertNull(creators.circle)
        assertTrue(creators.voiceActors.isEmpty())
    }

    // ------------------------------------------------------------------ budget

    @Test
    fun detailMetadataStaysWithinDensityBudget() {
        val video = buildVideoDetailMetadata(
            playerState(
                siteDisplayName = "站点",
                detail = VideoDetail(
                    item = mediaItem(views = 120, likes = 42, dateLabel = "2026-01-02"),
                    isPreviewOnly = true,
                ),
            ),
        )
        assertTrue("capsule budget is 3 but got ${video.pills.size}", video.pills.size <= 3)
        assertTrue("detail budget is 3 but got ${video.details.size}", video.details.size <= 3)

        val audio = buildAudioWorkMetadata(
            audioState(
                detail = VideoDetail(item = mediaItem(id = "RJ-001", rating = 4.5f, views = 120, dateLabel = "2026-01-02")),
                tracks = listOf(AudioTrackEntry(index = 0, title = "第一轨", folder = null, quality = "128k")),
            ),
        )
        assertTrue("capsule budget is 3 but got ${audio.pills.size}", audio.pills.size <= 3)
        assertTrue("detail budget is 3 but got ${audio.details.size}", audio.details.size <= 3)
    }
}
