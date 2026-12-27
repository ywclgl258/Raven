package com.raven.app.core.sitespi

import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteAccountList
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.model.accountSection
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountReadMenuTest {
    private val site = SiteId.ASMR100
    private val sessions = InMemorySiteSessionStore()
    private val requests = mutableListOf<SiteHttpRequest>()
    private var respond: suspend (SiteHttpRequest) -> SiteHttpResponse = { success(it) }
    private val http = object : HttpClientAdapter {
        override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
            requests += request
            return respond(request)
        }
    }

    private fun success(request: SiteHttpRequest) = SiteHttpResponse(200, request.url, body = "{}".encodeToByteArray())

    private suspend fun fetch(path: String, epoch: Long) {
        val urls = listOf("https://primary.example", "https://backup.example").map { it + path }
        sessions.accountJson(http, site, epoch, urls, emptyMap())
    }

    private val base = object : SitePlugin {
        override val descriptor = SiteDescriptor(
            site, "Audio", primaryKind = MediaKind.AUDIO, defaultHost = "primary.example",
            sections = listOf(SiteSectionSpec("recent", "Recent"), accountSection("saved", "Saved", SiteAccountList.FAVORITES)),
        )
        override val feedSource = object : FeedSource {
            override suspend fun loadHome(language: ComicLanguage) = error("No home request expected")
            override suspend fun loadFeed(request: FeedRequest): FeedPage {
                if (request.section == "recent") return FeedPage(emptyList(), title = "Recent")
                check(request.section == "saved")
                return sessions.readAccount(site) { epoch ->
                    fetch("/items?page=${request.page}&state=old&order=desc", epoch)
                    FeedPage(emptyList(), nextPage = request.page + 1)
                }
            }
        }
        override val accountFolders = AccountFolders(site, sessions, "Lists", MediaKind.AUDIO, { page, epoch ->
            fetch("/lists?scope=owned&page=$page", epoch)
            AccountFolderPage(listOf(AccountFolder("original", "Playlist")), page, false)
        }, { id, request, epoch ->
            fetch("/contents?id=$id&page=${request.page}", epoch)
            FeedPage(emptyList())
        })
    }

    private val saved = AccountListFilter("saved", "Saved", SiteAccountList.FAVORITES, null)
    private val spec = AccountReadSpec(
        "saved", AccountFilterSlot("/items", "state"), AccountFilterSlot("/lists", "scope"),
        AccountReadMenu(listOf(saved), "all"),
    )
    private val host = AccountReadPlugin(base, spec)

    @Test fun overlappingMenusKeepTheirOwnFilterAcrossMirrorRetries() = runTest {
        sessions.saveBearerToken(site, "first")
        val started = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        respond = { request ->
            if (requests.size == 1) {
                started.complete(Unit)
                resume.await()
                throw SiteException.Network("offline", site)
            }
            success(request)
        }
        val alias = saved.copy(id = "archive", title = "Archive", filter = "played_2")
        val updated = host.withMenu(AccountReadMenu(listOf(saved, alias)))
        val request = FeedRequest(site, section = "archive", page = 2)
        val loading = async { updated.feedSource.loadFeed(request) }
        started.await()
        host.feedSource.loadFeed(request.copy(section = "saved"))
        resume.complete(Unit)
        assertEquals(3, loading.await().nextPage)
        assertEquals("Recent", updated.feedSource.loadFeed(request.copy(section = "recent")).title)
        assertEquals(
            listOf(
                "https://primary.example/items?page=2&state=played_2&order=desc",
                "https://primary.example/items?page=2&order=desc",
                "https://backup.example/items?page=2&state=played_2&order=desc",
            ),
            requests.map { it.url },
        )
        requests.forEach {
            assertEquals(sessions.authEpoch(site), it.authEpoch)
            assertFalse(it.allowCache || it.allowCookies || it.allowRetry || it.followRedirects)
        }
    }

    @Test fun folderFiltersOnlyApplyToIndexAndSelectionsExpireOnAccountChange() = runTest {
        val folders = requireNotNull(host.accountFolders)
        assertTrue(runCatching { folders.list(1) }.exceptionOrNull() is SiteException.AuthRequired)
        assertTrue(requests.isEmpty())
        sessions.saveBearerToken(site, "first")
        val choice = folders.list(2).folders.single()
        assertNotEquals("original", choice.id)
        val request = FeedRequest(site, section = folders.section.id, category = choice.id)
        folders.load(request)
        assertEquals(listOf("/lists?scope=all&page=2", "/contents?id=original&page=1"), requests.map {
            it.url.removePrefix("https://primary.example")
        })
        sessions.saveBearerToken(site, "second")
        assertTrue(runCatching { folders.load(request) }.exceptionOrNull() is AccountFolders.SelectionExpired)
        assertEquals(2, requests.size)
    }

    @Test fun onlyCurrentSessionCanBeExpiredByAnUnauthorizedReply() = runTest {
        sessions.saveBearerToken(site, "first")
        val request = FeedRequest(site, section = "saved")
        respond = {
            sessions.saveBearerToken(site, "second")
            SiteHttpResponse(401, it.url)
        }
        assertTrue(runCatching { host.feedSource.loadFeed(request) }.exceptionOrNull() is SiteException.Cancelled)
        assertTrue(sessions.hasSession(site))
        respond = { SiteHttpResponse(401, it.url) }
        assertTrue(runCatching { host.feedSource.loadFeed(request) }.exceptionOrNull() is SiteException.AuthRequired)
        assertTrue(sessions.sessionExpired(site))
        assertEquals(2, requests.size)
    }

    @Test fun persistedPolicyRoundTripsAndRejectsUntrustedAliases() {
        assertEquals(spec, Json.decodeFromString<AccountReadSpec>(Json.encodeToString(spec)))
        for (alias in listOf(
            saved.copy(id = "recent"), saved.copy(id = AccountFolders.SECTION), saved.copy(title = "bad\nlabel"),
            saved.copy(filter = "ok&other=x"), saved.copy(filter = "%26"), saved.copy(filter = "x".repeat(65)),
        )) {
            assertThrows(IllegalArgumentException::class.java) { host.withMenu(AccountReadMenu(listOf(alias))) }
        }
        assertThrows(IllegalArgumentException::class.java) { host.withMenu(AccountReadMenu(listOf(saved, saved))) }
        assertTrue(requests.isEmpty())
    }

    @Test fun filtersRefuseAmbiguousOrUnexpectedTargets() {
        val filter = AccountQueryFilter(site, spec.listQuery, null)
        assertEquals("https://primary.example/items", filter.applyTo("https://primary.example/items?state=old"))
        for (target in listOf(
            "https://primary.example/items?state=old&state=old", "https://primary.example/login?state=old",
            "http://primary.example/items?state=old", "https://primary.example/items?state=old#fragment",
        )) {
            assertThrows(IllegalArgumentException::class.java) { filter.applyTo(target) }
        }
    }
}
