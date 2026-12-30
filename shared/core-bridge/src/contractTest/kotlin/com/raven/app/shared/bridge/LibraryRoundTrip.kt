package com.raven.app.shared.bridge

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/** Identical inputs and full expected values on Android and Windows. The caller owns a fresh private file. */
internal suspend fun verifyLibraryRoundTrip(open: () -> RavenCoreBridge) {
    fun sample(site: String, title: String, kind: String = "COMIC") = FavoriteRecordModel(
        siteId = site,
        targetId = "42",
        kind = kind,
        title = title,
        url = "https://example.invalid/$site/42",
        coverUrl = "https://example.invalid/$site/cover",
        addedAt = 1_700_000_000_123L,
        extra = """{"tag":"渡鸦","site":"$site"}""",
    )
    val a = sample("jmcomic", "渡鸦星空图册")
    val b = sample("hitomi", "星空原画")
    val frozenPhoto = sample("coserslove", "星空相册", "PHOTO")
    val frozenVideo = sample("cospie", "星空影像", "VIDEO")
    val hidden = PrivacySettingsModel(false, setOf("jmcomic"), setOf("hitomi"), setOf("shelf,42"))
    val insert = listOf("favorites", "library_search_fts")
    val delete = listOf("favorites", "favorite_folder_items", "library_search_fts")
    val visibility = listOf("app_settings", "library_search_fts")

    // The seeded watch-later shelf takes row 1. Prefix matches precede Chinese infix matches.
    val allHits = listOf(
        frozenVideo.hit(5), frozenPhoto.hit(4), b.hit(3), a.hit(2),
    )
    val visibleHits = allHits.filterNot { it.siteId == b.siteId }

    open().use { bridge ->
        check(bridge.healthCheck().dbUserVersion == 21)
        check(bridge.listFavorites().isEmpty())
        bridge.verifyEvents {
            for (item in listOf(a, b, frozenPhoto, frozenVideo)) {
                change(insert) { bridge.upsertFavorite(item) }
            }
            equal(listOf(frozenPhoto, frozenVideo, b, a), bridge.listFavorites())
            equal(allHits, bridge.searchLibrary(" 星空 ", 10))
            equal(allHits.take(2), bridge.searchLibrary("星空", 2))
            equal(listOf(a.hit(2)), bridge.searchLibrary("渡鸦星", 10))
            for (query in listOf("", "   ", "!!!", "不存在的标题")) {
                equal(emptyList(), bridge.searchLibrary(query, 50))
            }
            equal(emptyList(), bridge.searchLibrary("星空", 0))
            equal(emptyList(), bridge.searchLibrary("星空", -1))
            change(visibility) { bridge.setSiteHidden(b.siteId, true) }
            change(visibility) { bridge.setShelfHidden("shelf,42", true) }
            change(listOf("app_settings")) { bridge.setSiteIncognito(a.siteId, true) }
            equal(hidden, bridge.privacySettings())
            equal(visibleHits, bridge.searchLibrary("星空", 10))

            val error = try {
                bridge.settingPutString("privacy.hidden_site_ids", "[damaged")
                null
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                failure
            }
            check(error?.message == "detail=Invalid privacy setting: privacy.hidden_site_ids") {
                "Unexpected privacy failure: $error"
            }
            equal(hidden, bridge.privacySettings())
            // A subsequent commit bounds the stream. Neither failed writes nor missing rows may notify.
            bridge.deleteFavorite(a.siteId, a.kind, "missing")
            change(listOf("raven_v2_kv")) { bridge.kvPut("contract", "first") }
        }
    }
    open().use { bridge ->
        equal(listOf(frozenPhoto, frozenVideo, a), bridge.listFavorites())
        equal(visibleHits, bridge.searchLibrary("星空", 10))
        equal(hidden, bridge.privacySettings())
        check(bridge.isIncognito(a.siteId) && !bridge.isIncognito(b.siteId))
        bridge.verifyEvents {
            change(visibility) { bridge.setSiteHidden(b.siteId, false) }
            equal(allHits, bridge.searchLibrary("星空", 10))
            change(delete) { bridge.deleteFavorite(a.siteId, a.kind, a.targetId) }
            equal(listOf(frozenPhoto, frozenVideo, b), bridge.listFavorites())
            equal(allHits.dropLast(1), bridge.searchLibrary("星空", 10))
            change(listOf("app_settings")) { bridge.setGlobalIncognito(true) }
        }
    }
    open().use { bridge ->
        equal(listOf(frozenPhoto, frozenVideo, b), bridge.listFavorites())
        equal(allHits.dropLast(1), bridge.searchLibrary("星空", 10))
        equal(hidden.copy(globalIncognito = true, hiddenSiteIds = emptySet()), bridge.privacySettings())
        check(bridge.isIncognito(b.siteId))
        equal("first", bridge.kvGet("contract"))
        bridge.verifySlowCollector()
    }
}

private suspend fun RavenCoreBridge.verifySlowCollector() = coroutineScope {
    val first = CompletableDeferred<Unit>()
    val resume = CompletableDeferred<Unit>()
    val next = CompletableDeferred<DbInvalidationEventModel>()
    val slow = launch(start = CoroutineStart.UNDISPATCHED) {
        dbInvalidations.collect { event ->
            if (first.complete(Unit)) resume.await() else next.complete(event)
        }
    }
    val fast = Channel<DbInvalidationEventModel>(Channel.UNLIMITED)
    val observer = launch(start = CoroutineStart.UNDISPATCHED) {
        dbInvalidations.collect { fast.send(it) }
    }
    try {
        val kv = listOf("raven_v2_kv")
        fast.change(kv) { kvPut("burst", "start") }
        withTimeout(10_000) { first.await() }
        fast.change(listOf("app_settings", "library_search_fts")) { setSiteHidden("hitomi", true) }
        // Wait for each delivery to isolate JVM buffer overflow from the Rust broadcast queue.
        repeat(80) { i -> fast.change(kv) { kvPut("burst", i.toString()) } }
        resume.complete(Unit)
        equal(emptyList(), withTimeout(10_000) { next.await() }.tables)
        equal(setOf("hitomi"), privacySettings().hiddenSiteIds)
        equal(listOf("coserslove", "cospie"), listFavorites().map { it.siteId })
    } finally {
        slow.cancelAndJoin()
        observer.cancelAndJoin()
        fast.close()
    }
}

private fun FavoriteRecordModel.hit(row: Long) = LibrarySearchHitModel(
    rowId = row, source = "favorites", siteId = siteId, targetId = targetId, mediaId = targetId,
    kind = kind, title = title, subtitle = "", url = url, pageNumber = 0, positionMs = -1,
)

private fun <T> equal(expected: T, actual: T) {
    check(expected == actual) { "Expected $expected, got $actual" }
}

private suspend fun RavenCoreBridge.verifyEvents(
    block: suspend Channel<DbInvalidationEventModel>.() -> Unit,
) = coroutineScope {
    val events = Channel<DbInvalidationEventModel>(Channel.UNLIMITED)
    val collector = launch(start = CoroutineStart.UNDISPATCHED) {
        dbInvalidations.collect { events.send(it) }
    }
    try {
        events.block()
    } finally {
        collector.cancelAndJoin()
        events.close()
    }
    val after = Channel<DbInvalidationEventModel>(Channel.UNLIMITED)
    val observer = launch(start = CoroutineStart.UNDISPATCHED) {
        dbInvalidations.collect { after.send(it) }
    }
    try {
        after.change(listOf("raven_v2_kv")) { kvPut("after-cancel", "alive") }
        check(events.tryReceive().isClosed)
    } finally {
        observer.cancelAndJoin()
        after.close()
    }
}

private suspend fun Channel<DbInvalidationEventModel>.change(tables: List<String>, write: () -> Unit) {
    val before = System.currentTimeMillis()
    write()
    val event = withTimeout(10_000) { receive() }
    equal(tables, event.tables)
    val after = System.currentTimeMillis()
    // Rust and the JVM can sample different Windows clock resolutions within a scheduler tick.
    val tickMs = 16L
    check(event.timestampMs in (before - tickMs)..(after + tickMs)) {
        "Commit timestamp outside $before..$after: $event"
    }
}
