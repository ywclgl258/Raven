package com.raven.app

import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.sitespi.CommentAction
import com.raven.app.core.sitespi.CommentCommand
import com.raven.app.core.sitespi.CopyAppProtocol
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.WorkDeclaration
import java.io.EOFException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SiteCallPolicyTest {
    private val site = SiteDescriptor(
        SiteId.IWARA, "Demo", primaryKind = MediaKind.VIDEO, defaultHost = "demo.example",
        networkProfile = SiteNetworkProfile(apiHosts = setOf("api.demo.example"), mediaDomains = setOf("cdn.demo.example")),
    )
    private val input = SiteLoginInput("demo", "fixture-密码&+", setOf("https://api.demo.example/login"))
    private val request = SiteHttpRequest(
        "https://api.demo.example/login", site.id, SiteHttpMethod.POST, SiteRequestKind.API,
        body = """{"user":"demo","password":"${input.marker}"}""".encodeToByteArray(), contentType = "application/json",
    )

    @Test fun onlyFirstAnonymousVideoPageCanRecoverWithinOriginalBudget() = runTest {
        val policy = SiteCallPolicy(site, operation = "video")
        val page = policy.authorize(SiteHttpRequest("https://demo.example/item"))
        val http = InterruptedClient()
        assertEquals(200, policy.execute(http, page).code)
        assertEquals(listOf(page, page), http.requests)
        repeat(policy.requestLimit - 2) { policy.execute(http, page) }
        val exhausted = runCatching { policy.execute(http, page) }.exceptionOrNull()
        assertTrue(exhausted is IllegalArgumentException)
        assertEquals(policy.requestLimit, http.requests.size)
    }

    @Test fun noReplayForSessionSubmissionOrRepeatedFailure() = runTest {
        val page = SiteHttpRequest("https://demo.example/item")
        val reads = listOf(
            SiteCallPolicy(site, operation = "feed") to page,
            SiteCallPolicy(site, accountEpoch = 3, operation = "video") to page.copy(sessionScope = RequestSessionScope.SITE),
            SiteCallPolicy(site, operation = "video") to request,
            SiteCallPolicy(site, operation = "video") to page.copy(rangeHeader = "bytes=0-15"),
        )
        for ((policy, read) in reads) {
            val http = InterruptedClient()
            val error = runCatching { policy.execute(http, policy.authorize(read)) }.exceptionOrNull()
            assertTrue(error is SiteException.Network)
            assertEquals(1, http.requests.size)
        }
        val video = SiteCallPolicy(site, operation = "video")
        val offline = InterruptedClient(failures = 3)
        val error = runCatching { video.execute(offline, video.authorize(page)) }.exceptionOrNull()
        assertTrue(error is SiteException.Network)
        assertEquals(2, offline.requests.size)
    }

    private class InterruptedClient(private val failures: Int = 1) : HttpClientAdapter {
        val requests = mutableListOf<SiteHttpRequest>()
        override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
            requests += request
            if (requests.size <= failures) throw SiteException.Network("interrupted", request.siteId, EOFException())
            return SiteHttpResponse(code = 200, finalUrl = request.url)
        }
    }

    @Test fun passwordOnlyMaterializesInsideAnApprovedPost() {
        val policy = SiteCallPolicy(site, accountEpoch = 7, login = input)
        val approved = policy.authorize(request)
        val json = Json.parseToJsonElement(requireNotNull(approved.body).decodeToString()).jsonObject
        assertEquals("fixture-密码&+", json.getValue("password").jsonPrimitive.content)
        assertFalse(input.payload.contains("fixture-"))
        assertFalse(approved.allowCookies || approved.allowRetry || approved.followRedirects)
        assertEquals(RequestSessionScope.ISOLATED, approved.sessionScope)
        val form = "username=demo&salt=23&password=" + HtmlUrlCleaner.encodeQueryParam(CopyAppProtocol.encodeLoginPassword(input.marker, 23))
        val encoded = policy.authorize(request.copy(body = form.encodeToByteArray(), contentType = "application/x-www-form-urlencoded"))
        val expected = HtmlUrlCleaner.encodeQueryParam(CopyAppProtocol.encodeLoginPassword("fixture-密码&+", 23))
        assertEquals("username=demo&salt=23&password=$expected", requireNotNull(encoded.body).decodeToString())
        val email = request.copy(body = """{"email":"demo","password":"${input.marker}"}""".encodeToByteArray())
        assertFalse(policy.authorize(email).allowCookies)
        for (bad in listOf(
            request.copy(body = """{"email":"demo","user":"demo","password":"${input.marker}"}""".encodeToByteArray()),
            request.copy(siteId = SiteId.HANIME1),
            request.copy(body = """{"user":"other","password":"${input.marker}"}""".encodeToByteArray()),
            request.copy(url = "https://cdn.demo.example/login"),
            request.copy(url = "https://api.demo.example/other"),
            request.copy(url = "https://evil.example/login"),
            request.copy(body = null, method = SiteHttpMethod.GET, url = "https://api.demo.example/?p=${input.marker}"),
            request.copy(headers = mapOf("Authorization" to "forbidden")),
        )) assertTrue(runCatching { policy.authorize(bad) }.isFailure)
    }

    @Test fun credentialsAreRebuiltByHostAndReadOnlyRequestsCannotSendThemInPostBodies() {
        val policy = SiteCallPolicy(site, accountEpoch = 3, handle = "opaque")
        val get = request.copy(
            method = SiteHttpMethod.GET, body = null, contentType = null, rangeHeader = "bytes=12-45", timeoutMs = 90_000L,
            headers = mapOf("Authorization" to "Bearer opaque", "X-Site" to "demo.example"),
        )
        val approved = policy.authorize(get)
        assertEquals(mapOf("X-Site" to "demo.example"), approved.headers)
        assertEquals(get.rangeHeader, approved.rangeHeader)
        assertEquals(40_000L, approved.timeoutMs)
        assertEquals(3L, approved.authEpoch)
        assertTrue(runCatching { policy.authorize(get.copy(headers = mapOf("Authorization" to "Bearer real"))) }.isFailure)
        assertTrue(runCatching { policy.authorize(get.copy(rangeHeader = "bytes=12-45,55-60")) }.isFailure)
        val post = policy.authorize(request)
        assertEquals(RequestSessionScope.ISOLATED, post.sessionScope)
        assertFalse(post.allowCookies || post.followRedirects || post.allowRetry)
    }

    @Test fun signedOriginUsesExactAnonymousApiAndRejectsCredentialsOrScopeChanges() {
        val migrated = site.copy(defaultHost = "new.example", mirrorHosts = listOf("mirror.example"))
        val policy = SiteCallPolicy(migrated, signedOrigins = true)
        val get = SiteHttpRequest("https://api.demo.example/", site.id, kind = SiteRequestKind.API)
        val approved = policy.authorize(get)
        assertEquals(RequestSessionScope.ISOLATED, approved.sessionScope)
        assertFalse(approved.allowCookies || approved.followRedirects || approved.allowRetry)
        assertEquals("https://mirror.example/", policy.authorize(get.copy(url = "https://mirror.example/")).url)
        for (rejected in listOf(
            get.copy(url = "https://www.new.example/"),
            get.copy(url = "https://demo.example/"),
            get.copy(url = "https://cdn.demo.example/"),
            get.copy(url = "https://api.demo.example:444/"),
            get.copy(headers = mapOf("Authorization" to "Bearer old-token")),
            get.copy(headers = mapOf("Cookie" to "old-session=fixture")),
            get.copy(headers = mapOf("Referer" to "https://demo.example/")),
            request,
        )) assertTrue(rejected.url, runCatching { policy.authorize(rejected) }.isFailure)
    }

    @Test fun onlyTheExactInteractionMayUseTheHostToken() {
        val host = CopyAppProtocol.COPY_API_HOSTS.first()
        val manga = site.copy(
            id = SiteId.MANGACOPY,
            networkProfile = SiteNetworkProfile(apiHosts = setOf(host, "api.demo.example")),
        )
        val command = CommentCommand("https://demo.example/comic/book", false, CommentAction.REPLY, "12", "a & b", "parent")
        val post = SiteHttpRequest(
            "https://$host/api/v3/member/comment?platform=3", manga.id, SiteHttpMethod.POST, SiteRequestKind.API,
            headers = mapOf("Authorization" to "Token ref"), contentType = "application/x-www-form-urlencoded",
            body = "comic_id=parent&comment=a+%26+b&reply_id=12".encodeToByteArray(),
        )
        fun policy(handle: String? = "ref") = SiteCallPolicy(
            manga, accountEpoch = 6, handle = handle, operation = WorkDeclaration.INTERACT, payload = Json.encodeToString(command),
        )
        val allowed = policy().authorize(post)
        assertEquals(RequestSessionScope.SITE, allowed.sessionScope)
        assertEquals(6L, allowed.authEpoch)
        assertFalse(allowed.allowCookies || allowed.followRedirects || allowed.allowRetry || allowed.allowCache)
        assertTrue(allowed.headers.isEmpty())
        assertTrue(runCatching { policy(null).authorize(post) }.isFailure)
        assertEquals(RequestSessionScope.ISOLATED, SiteCallPolicy(manga, 6, handle = "ref").authorize(post).sessionScope)
        val form = requireNotNull(post.body).decodeToString()
        for (bad in listOf(
            post.copy(url = post.url.replace(host, "api.demo.example")),
            post.copy(url = post.url.replace("comment?", "logout?")),
            post.copy(url = post.url.replace("comment?", "bookcomment?")),
            post.copy(headers = emptyMap()),
            post.copy(headers = mapOf("Authorization" to "Token other")),
            post.copy(kind = SiteRequestKind.PAGE),
            post.copy(contentType = "application/json"),
            post.copy(body = form.replace("parent", "other").encodeToByteArray()),
            post.copy(body = form.replace("a+", "b+").encodeToByteArray()),
            post.copy(body = form.replace("12", "13").encodeToByteArray()),
            post.copy(body = "$form&extra=value".encodeToByteArray()),
        )) assertTrue(runCatching { policy().authorize(bad) }.isFailure)
    }

    @Test fun standaloneCodeCannotPromoteItselfToACredentialedRequest() {
        val added = site.copy(id = SiteId("standalone"))
        val policy = SiteCallPolicy(added)
        val get = SiteHttpRequest("https://demo.example/", added.id, headers = mapOf("Accept" to "text/html"))
        val allowed = policy.authorize(get)
        assertFalse(allowed.allowCookies)
        assertEquals(RequestSessionScope.ISOLATED, allowed.sessionScope)
        assertTrue(runCatching { policy.authorize(request.copy(siteId = added.id)) }.isFailure)
        assertTrue(runCatching { policy.authorize(get.copy(headers = mapOf("Cookie" to "forbidden"))) }.isFailure)
        val read = SiteCallPolicy(site, accountEpoch = 9).authorize(get.copy(siteId = site.id))
        assertEquals(9L, read.authEpoch)
        assertTrue(read.allowCookies)
        assertFalse(read.followRedirects)
    }
}
