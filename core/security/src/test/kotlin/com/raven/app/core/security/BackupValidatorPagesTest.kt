package com.raven.app.core.security

import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.ImageFavorite
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenBackupPayload
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.ReadingSession
import com.raven.app.core.model.SavedSearch
import com.raven.app.core.model.SearchHistoryEntry
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.ShelfItem
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SmartShelf
import com.raven.app.core.model.SmartShelfRule
import com.raven.app.core.model.TagTranslationEntry
import com.raven.app.core.model.TimeBookmark
import com.raven.app.core.model.WatchProgress
import com.raven.app.core.sitespi.SiteCatalog
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteStatus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class BackupValidatorPagesTest {
    private val json = Json { encodeDefaults = true }
    private val archived = SiteId.of("archived")
    private val registry = SiteRegistry(emptyList()).apply {
        val plugin = object : SitePlugin {
            override val descriptor = SiteDescriptor(
                id = archived,
                displayName = "Archived",
                primaryKind = MediaKind.COMIC,
                defaultHost = "archive.example",
            )
        }
        install(SiteCatalog(listOf(plugin), mapOf(archived to SiteStatus.RETIRED)))
    }
    private val validator = BackupValidator { error("Use the supplied registry snapshot") }
    private val empty = RavenBackupPayload(exportedAt = 42L)
    private val shelf = Shelf("s", "Shelf")
    private val item = ShelfItem("s", archived, "cover", "/cover", MediaKind.COMIC, "Book")

    private fun chapter(index: Int) = ReadingProgress(
        siteId = archived,
        mediaId = "work:$index",
        url = "/$index",
        title = "Chapter $index",
        kind = MediaKind.SERIAL_COMIC,
        currentPage = 1,
        totalPages = 10,
        updatedAt = index.toLong(),
        seriesId = if (index % 2 == 0) "work" else null,
    )

    /** Split the serialized wire lists independently of the validator's field selectors. */
    private fun validatePaged(
        payload: RavenBackupPayload,
        pageSize: Int,
        onPage: (String, RavenBackupPayload) -> Unit = { _, _ -> },
    ): BackupSummary {
        val fields = Json.encodeToJsonElement(payload).jsonObject
        val header = JsonObject(fields.filterValues { it !is JsonArray })
        return validator.validatePages(
            metadata = Json.decodeFromJsonElement(header),
            registry = registry,
            pages = { name ->
                val rows = fields[name] as? JsonArray
                rows.orEmpty().asSequence().chunked(pageSize).map { chunk ->
                    val page = JsonObject(mapOf("exportedAt" to fields.getValue("exportedAt"), name to JsonArray(chunk)))
                    Json.decodeFromJsonElement<RavenBackupPayload>(page)
                }
            },
            onPage = onPage,
        )
    }

    private fun assertRejected(payload: RavenBackupPayload, pageSize: Int = 1) {
        val whole = assertThrows(BackupValidationException::class.java) { validator.validate(payload, registry) }
        val paged = assertThrows(BackupValidationException::class.java) { validatePaged(payload, pageSize) }
        assertEquals(whole.message, paged.message)
    }

    @Test
    fun pagedSummaryCountsDistinctWorksAndResolvesLateCoversInWireOrder() {
        val payload = empty.copy(
            appVersion = "2.0",
            watchProgress = listOf(
                WatchProgress(SiteId.RETIRED_KBJ, "a", "https://kbj.im/a", "A", positionMs = 0, durationMs = 1, updatedAt = 2),
            ),
            readingProgress = List(602, ::chapter) + chapter(602).copy(siteId = SiteId.RETIRED_KBJ),
            shelves = listOf(shelf.copy(coverCompositeKey = item.compositeKey), Shelf("other", "Other")),
            shelfItems = List(301) { item.copy(mediaId = "id-$it") } + item,
            searchHistory = listOf(SearchHistoryEntry(SiteId.GLOBAL, "all", searchedAt = 1)),
            siteLanguages = mapOf(SiteId.LOCAL to ComicLanguage.ALL),
            settings = mapOf("active_site_id" to " COSERTV ", "cross_search_site_ids" to "ARCHIVED,kBj"),
            customTagTranslations = listOf(TagTranslationEntry(rawSlug = "tag", chineseName = "标签")),
            readingSessions = listOf(ReadingSession(archived, "work", "COMIC", startedAt = 1, durationMs = 2)),
        )
        val visited = mutableListOf<String>()
        val actual = validatePaged(payload, 150) { name, _ -> visited.add(name) }
        assertEquals(validator.validate(payload, registry), actual)
        assertEquals(2, actual.readingProgressCount)
        assertEquals(302, actual.shelfItemsCount)
        assertEquals(1, actual.searchHistoryCount)
        assertEquals(1, actual.customTagTranslationsCount)
        assertEquals(listOf(SiteId.RETIRED_KBJ, archived, SiteId.LOCAL, SiteId.RETIRED_COSERTV), actual.siteIdsPresent.toList())
        assertEquals(listOf(SiteId.RETIRED_KBJ, archived, SiteId.RETIRED_COSERTV), actual.retiredSiteIdsPresent.toList())
        assertEquals(
            listOf("watchProgress") + List(5) { "readingProgress" } + "shelves" + List(3) { "shelfItems" } +
                listOf("searchHistory", "customTagTranslations", "readingSessions"),
            visited,
        )
    }

    @Test
    fun emptyListsAreRequestedOnceInDeclarationOrderAndDoNotTriggerCallbacks() {
        val requests = mutableListOf<String>()
        val summary = validator.validatePages(
            metadata = empty,
            registry = registry,
            pages = { name ->
                requests.add(name)
                emptySequence()
            },
            onPage = { _, _ -> error("Unexpected page") },
        )
        val fields = json.encodeToJsonElement(empty).jsonObject
        assertEquals(fields.filterValues { it is JsonArray }.keys.toList(), requests)
        assertEquals(validator.validate(empty, registry), summary)
    }

    @Test
    fun rejectsNonAdjacentDuplicateIdsInEveryUniqueCollection() {
        val ids = listOf("a", "b", "a")
        assertRejected(empty.copy(shelves = ids.map { shelf.copy(id = it) }))
        assertRejected(empty.copy(smartShelves = ids.map { SmartShelf(it, "Smart", SmartShelfRule.RECENT) }))
        assertRejected(empty.copy(savedSearches = ids.map { SavedSearch(it, "Saved", siteIds = listOf(archived)) }))
        assertRejected(empty.copy(timeBookmarks = ids.map { TimeBookmark(it, archived, "m", "/m", "M", positionMs = 1) }))
        assertRejected(empty.copy(imageFavorites = ids.map { ImageFavorite(it, archived, "m", "M", "/m", "", 1) }))
    }

    @Test
    fun shelfReferencesAndCoversMustMatchTheirOwnShelfAcrossPages() {
        val shelves = listOf(shelf.copy(coverCompositeKey = item.compositeKey), Shelf("other", "Other"))
        val first = item.copy(mediaId = "first")
        assertRejected(empty.copy(shelves = shelves, shelfItems = listOf(first, item.copy(shelfId = "other"))))
        assertRejected(empty.copy(shelves = shelves, shelfItems = listOf(item, first.copy(shelfId = "missing"))))
        assertRejected(empty.copy(shelves = shelves))
    }

    @Test
    fun enforcesPerSiteWorkHistoryAndCollectionCapsAcrossPages() {
        val works = List(BackupValidator.MAX_HISTORY_PER_SITE + 1) { chapter(it).copy(seriesId = "work-$it") }
        assertRejected(empty.copy(readingProgress = works), 150)
        val queries = List(BackupValidator.MAX_SEARCH_HISTORY_PER_SITE + 1) {
            SearchHistoryEntry(SiteId.of(if (it % 2 == 0) " ARCHIVED " else "archived"), "q$it", searchedAt = 1)
        }
        assertRejected(empty.copy(searchHistory = queries), 10)
        val shelves = List(BackupValidator.MAX_SHELVES + 1) { shelf.copy(id = "s-$it") }
        assertRejected(empty.copy(shelves = shelves), 150)
    }

    @Test
    fun enforcesTheShelfItemCapWithoutAccumulatingPages() {
        val limit = BackupValidator.MAX_ITEMS_PER_SHELF
        var accepted = 0
        assertThrows(BackupValidationException::class.java) {
            validator.validatePages(
                metadata = empty,
                registry = registry,
                pages = { name ->
                    when (name) {
                        "shelves" -> sequenceOf(empty.copy(shelves = listOf(shelf)))
                        "shelfItems" -> (0..limit).asSequence().chunked(125).map { indices ->
                            empty.copy(shelfItems = indices.map { item.copy(mediaId = it.toString()) })
                        }
                        else -> emptySequence()
                    }
                },
                onPage = { _, page -> accepted += page.shelfItems.size },
            )
        }
        assertEquals(limit, accepted)
    }

    @Test
    fun validatesMetadataAndStopsBeforeReadingPastAnInvalidPage() {
        assertRejected(empty.copy(settings = mapOf("native_cookies" to "invalid")))
        assertRejected(empty.copy(siteLanguages = mapOf(SiteId.of("unknown") to ComicLanguage.ALL)))
        val first = empty.copy(readingProgress = listOf(chapter(1)))
        val invalid = empty.copy(readingProgress = listOf(chapter(2).copy(url = "https://archive.example.invalid/2")))
        val callbacks = mutableListOf<RavenBackupPayload>()
        assertThrows(BackupValidationException::class.java) {
            validator.validatePages(
                metadata = empty,
                registry = registry,
                pages = { name ->
                    if (name != "readingProgress") emptySequence() else sequence {
                        yield(first)
                        assertEquals(listOf(first), callbacks)
                        yield(invalid)
                        error("Read past an invalid page")
                    }
                },
                onPage = { _, page -> callbacks.add(page) },
            )
        }
        assertEquals(listOf(first), callbacks)
    }
}
