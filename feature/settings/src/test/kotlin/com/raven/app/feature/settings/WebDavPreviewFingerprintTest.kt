package com.raven.app.feature.settings

import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.NovelAnnotation
import com.raven.app.core.model.PlaybackPreferences
import com.raven.app.core.model.RavenBackupPayload
import com.raven.app.core.model.ReaderPreferences
import com.raven.app.core.model.ReadingSession
import com.raven.app.core.model.ReadingSessionKind
import com.raven.app.core.model.SavedSearch
import com.raven.app.core.model.SeriesFollow
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagSubscription
import com.raven.app.core.model.TagTranslationEntry
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.encodeToStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class WebDavPreviewFingerprintTest {
    private val page = RavenBackupPayload(exportedAt = 123456L)
    private val escaped = "渡鸦 🪶\n\t\"quoted\"\\path\u0000]},{\"settings\":["
    private val metadata = page.copy(
        appVersion = "1.2.2",
        siteLanguages = linkedMapOf(SiteId.WNACG to ComicLanguage.CHINESE, SiteId.HITOMI to ComicLanguage.JAPANESE),
        settings = linkedMapOf("z" to escaped, "a\"" to "\r\n", "empty" to ""),
    )

    @Test
    fun emptyListsAreOmittedAndMapsKeepInsertionOrder() {
        listOf(page, metadata, metadata.copy(settings = emptyMap()), metadata.copy(siteLanguages = emptyMap())).forEach {
            assertV2(it, WebDavPreviewFingerprint(it))
        }
    }

    @Test
    fun onlySyntheticShelfTimesAndV2RefreshFieldsAreIgnored() {
        val system = Shelf(Shelf.WATCH_LATER_ID, "稍后看", isSystem = true, createdAt = page.exportedAt)
        val custom = Shelf("mine", escaped, createdAt = page.exportedAt)
        val tag = TagSubscription(
            SiteId.HITOMI, "slug", escaped, "https://example.org/tag",
            createdAt = 1, lastCheckedAt = 2, avgUpdateIntervalMs = 3, nextCheckAfterMs = 4,
        )
        val series = SeriesFollow(
            SiteId.HITOMI, "series", escaped, "https://example.org/series",
            lastCheckedAt = 5, seenChapterIds = listOf("b", escaped), avgUpdateIntervalMs = 6, nextCheckAfterMs = 7,
        )
        val search = SavedSearch("saved", escaped, siteIds = listOf(SiteId.HITOMI), lastCheckedAt = 8)
        val payload = metadata.copy(
            shelves = listOf(system, custom),
            tagSubscriptions = listOf(tag),
            seriesFollows = listOf(series),
            savedSearches = listOf(search),
        )
        val preview = WebDavPreviewFingerprint(metadata)
        payload.shelves.forEach { preview.append("shelves", page.copy(shelves = listOf(it))) }
        preview.append("tagSubscriptions", page.copy(tagSubscriptions = payload.tagSubscriptions))
        preview.append("seriesFollows", page.copy(seriesFollows = payload.seriesFollows))
        preview.append("savedSearches", page.copy(savedSearches = payload.savedSearches))
        val normalized = payload.copy(
            exportedAt = 0,
            appVersion = "",
            shelves = listOf(system.copy(createdAt = 0, modifiedAt = 0), custom),
            tagSubscriptions = listOf(tag.copy(lastCheckedAt = null, avgUpdateIntervalMs = null, nextCheckAfterMs = null)),
            seriesFollows = listOf(series.copy(lastCheckedAt = null)),
            savedSearches = listOf(search.copy(lastCheckedAt = null)),
        )
        assertV2(payload, preview, normalized)

        val edited = page.copy(shelves = listOf(system.copy(modifiedAt = page.exportedAt + 1)))
        assertV2(edited, WebDavPreviewFingerprint(page).apply { append("shelves", edited) })
    }

    @Test
    fun pageBoundariesPreserveEscapesNumbersAndMetadataBetweenCollections() {
        val payload = metadata.copy(
            playbackPreferences = listOf(PlaybackPreferences(defaultSpeed = 1.125f)),
            readerPreferences = listOf(ReaderPreferences(tapZoneActions = escaped), ReaderPreferences()),
            customTagTranslations = List(1201) {
                TagTranslationEntry(rawSlug = "slug-$it", chineseName = escaped, intro = escaped.repeat(8))
            },
            novelAnnotations = listOf(NovelAnnotation(siteId = SiteId.LOCAL, mediaId = "n", chapterId = "1", note = escaped)),
            readingSessions = List(301) {
                ReadingSession(SiteId.LOCAL, "n", ReadingSessionKind.NOVEL, escaped, startedAt = it.toLong(), durationMs = 55)
            },
        )
        for (size in listOf(1, 37, 150)) {
            val preview = WebDavPreviewFingerprint(metadata)
            preview.append("playbackPreferences", page.copy(playbackPreferences = payload.playbackPreferences))
            preview.append("readerPreferences", page.copy(readerPreferences = payload.readerPreferences))
            payload.customTagTranslations.chunked(size).forEach {
                preview.append("customTagTranslations", page.copy(customTagTranslations = it))
            }
            preview.append("novelAnnotations", page.copy(novelAnnotations = payload.novelAnnotations))
            payload.readingSessions.chunked(size).forEach {
                preview.append("readingSessions", page.copy(readingSessions = it))
            }
            assertV2(payload, preview)
        }
    }

    @Test
    fun reorderedOrMislabeledPagesFail() {
        val readers = page.copy(readerPreferences = listOf(ReaderPreferences()))
        val playback = page.copy(playbackPreferences = listOf(PlaybackPreferences()))
        val preview = WebDavPreviewFingerprint(page)
        preview.append("readerPreferences", readers)
        assertThrows(IllegalArgumentException::class.java) { preview.append("playbackPreferences", playback) }
        assertThrows(IllegalArgumentException::class.java) {
            WebDavPreviewFingerprint(page).append("readerPreferences", playback)
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    private fun assertV2(
        payload: RavenBackupPayload,
        preview: WebDavPreviewFingerprint,
        normalized: RavenBackupPayload = payload.copy(exportedAt = 0, appVersion = ""),
    ) {
        val bytes = ByteArrayOutputStream()
        Json.encodeToStream(RavenBackupPayload.serializer(), normalized, bytes)
        val expected = "v2:" + MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray()).toHexString()
        assertEquals(expected, webDavContentFingerprint(payload))
        assertEquals(expected, preview.finish())
    }
}
