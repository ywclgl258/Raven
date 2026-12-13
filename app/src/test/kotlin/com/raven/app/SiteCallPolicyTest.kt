package com.raven.app

import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.sitespi.CopyAppProtocol
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteRequestKind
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
        for (bad in listOf(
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
