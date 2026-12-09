package com.raven.app.core.database

import com.raven.app.core.database.converter.RavenMediaTypeConverters
import com.raven.app.core.database.converter.RavenReadingTypeConverters
import com.raven.app.core.database.converter.RavenTypeConverters
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.DownloadErrorCategory
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.ReaderFit
import com.raven.app.core.model.ReaderMode
import com.raven.app.core.model.ReaderStartPosition
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SmartShelfRule
import com.raven.app.core.model.StorageLocation
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.TagTranslationSource
import org.junit.Assert.assertEquals
import org.junit.Test

class RavenTypeConvertersTest {

    private val converters = RavenTypeConverters()
    private val mediaEnums = RavenMediaTypeConverters()
    private val readingEnums = RavenReadingTypeConverters()

    @Test
    fun `list and map converters round trip and recover from invalid json`() {
        val strings = listOf("alpha", "beta-2", "中文标签")
        assertEquals(strings, converters.toStringList(converters.fromStringList(strings)))
        assertEquals(emptyList<String>(), converters.toStringList("not-json"))
        assertEquals("[]", converters.fromStringList(emptyList()))

        val ints = listOf(1, 3, 5, 8, 13)
        assertEquals(ints, converters.toIntList(converters.fromIntList(ints)))
        assertEquals(emptyList<Int>(), converters.toIntList("{broken"))

        val map = mapOf("k1" to "v1", "namespace" to "character")
        assertEquals(map, converters.toStringMap(converters.fromStringMap(map)))
        assertEquals(emptyMap<String, String>(), converters.toStringMap("corrupt"))
    }

    @Test
    fun `advanced search filters and media item round trip faithfully`() {
        val filters = AdvancedSearchFilters(
            includeTags = listOf("3d", "animated"),
            excludeTags = listOf("ai_generated"),
            category = "doujinshi",
            brand = "studio-x",
            year = 2026,
            month = 4,
            minDurationMinutes = 5,
            maxDurationMinutes = 30,
            minPages = 20,
            maxPages = 200,
            minRating = 4,
        )
        assertEquals(
            filters,
            converters.toAdvancedSearchFilters(converters.fromAdvancedSearchFilters(filters)),
        )
        assertEquals(AdvancedSearchFilters(), converters.toAdvancedSearchFilters("{invalid"))

        val item = MediaItem(
            siteId = SiteId.COSPLAYTELE,
            id = "post-42",
            url = "https://cosplaytele.com/post-42/",
            kind = MediaKind.PHOTO,
            title = "Sample Gallery",
            coverUrl = "https://cdn.example/cover.jpg",
            coverAspectRatio = 0.75f,
            pageCount = 64,
            author = AuthorRef(id = "a1", name = "Model A", role = "cosplayer"),
            tags = listOf(TagRef(slug = "genshin", label = "Genshin", count = 120)),
            language = "zh",
            extra = mapOf("mirror" to "primary"),
        )
        assertEquals(item, converters.toMediaItem(converters.fromMediaItem(item)))
    }

    @Test
    fun `all enum converters round trip and degrade safely on unknown tokens`() {
        MediaKind.entries.forEach { assertEquals(it, mediaEnums.toMediaKind(mediaEnums.fromMediaKind(it))) }
        assertEquals(MediaKind.VIDEO, mediaEnums.toMediaKind("UNKNOWN"))

        FavoriteKind.entries.forEach { assertEquals(it, mediaEnums.toFavoriteKind(mediaEnums.fromFavoriteKind(it))) }
        assertEquals(FavoriteKind.VIDEO, mediaEnums.toFavoriteKind("UNKNOWN"))

        SmartShelfRule.entries.forEach { assertEquals(it, readingEnums.toSmartShelfRule(readingEnums.fromSmartShelfRule(it))) }
        assertEquals(SmartShelfRule.UNFINISHED, readingEnums.toSmartShelfRule("UNKNOWN"))

        SearchScope.entries.forEach { assertEquals(it, readingEnums.toSearchScope(readingEnums.fromSearchScope(it))) }
        assertEquals(SearchScope.ALL, readingEnums.toSearchScope("UNKNOWN"))

        FeedSort.entries.forEach { assertEquals(it, readingEnums.toFeedSort(readingEnums.fromFeedSort(it))) }
        assertEquals(FeedSort.DEFAULT, readingEnums.toFeedSort("UNKNOWN"))

        ComicLanguage.entries.forEach { assertEquals(it, readingEnums.toComicLanguage(readingEnums.fromComicLanguage(it))) }
        assertEquals(ComicLanguage.ALL, readingEnums.toComicLanguage("UNKNOWN"))

        InboxSourceKind.entries.forEach { assertEquals(it, mediaEnums.toInboxSourceKind(mediaEnums.fromInboxSourceKind(it))) }
        assertEquals(InboxSourceKind.TAG_SUBSCRIPTION, mediaEnums.toInboxSourceKind("UNKNOWN"))

        ReaderMode.entries.forEach { assertEquals(it, readingEnums.toReaderMode(readingEnums.fromReaderMode(it))) }
        assertEquals(ReaderMode.STRIP, readingEnums.toReaderMode("UNKNOWN"))

        ReaderFit.entries.forEach { assertEquals(it, readingEnums.toReaderFit(readingEnums.fromReaderFit(it))) }
        assertEquals(ReaderFit.WIDTH, readingEnums.toReaderFit("UNKNOWN"))

        ReaderStartPosition.entries.forEach {
            assertEquals(it, readingEnums.toReaderStartPosition(readingEnums.fromReaderStartPosition(it)))
        }
        assertEquals(ReaderStartPosition.RESUME, readingEnums.toReaderStartPosition("UNKNOWN"))

        DownloadKind.entries.forEach { assertEquals(it, mediaEnums.toDownloadKind(mediaEnums.fromDownloadKind(it))) }
        assertEquals(DownloadKind.VIDEO, mediaEnums.toDownloadKind("UNKNOWN"))

        DownloadStatus.entries.forEach { assertEquals(it, mediaEnums.toDownloadStatus(mediaEnums.fromDownloadStatus(it))) }
        assertEquals(DownloadStatus.QUEUED, mediaEnums.toDownloadStatus("UNKNOWN"))

        DownloadErrorCategory.entries.forEach {
            assertEquals(it, mediaEnums.toDownloadErrorCategory(mediaEnums.fromDownloadErrorCategory(it)))
        }
        assertEquals(DownloadErrorCategory.UNKNOWN, mediaEnums.toDownloadErrorCategory("UNKNOWN_ERR"))

        StorageLocation.entries.forEach {
            assertEquals(it, mediaEnums.toStorageLocation(mediaEnums.fromStorageLocation(it)))
        }
        assertEquals(StorageLocation.PRIVATE, mediaEnums.toStorageLocation("UNKNOWN"))

        TagTranslationSource.entries.forEach {
            assertEquals(it, readingEnums.toTagTranslationSource(readingEnums.fromTagTranslationSource(it)))
        }
        assertEquals(TagTranslationSource.USER_CUSTOM, readingEnums.toTagTranslationSource("UNKNOWN"))
    }
}
