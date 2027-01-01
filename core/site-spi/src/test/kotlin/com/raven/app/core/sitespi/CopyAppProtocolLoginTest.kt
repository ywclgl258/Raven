package com.raven.app.core.sitespi

import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CopyAppProtocolLoginTest {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    @Test
    fun formatCopyLoginErrorDistinguishesIpBlockFromCredentialError() {
        val blockedByText = CopyAppProtocol.formatCopyLoginError(
            code = 200,
            message = "請到官網更新最新APP，下載過破解版本將限制訪問",
            siteId = SiteId.MANGACOPY,
            displayName = "拷贝漫画",
        )
        assertTrue(blockedByText is SiteException.Forbidden)
        assertTrue(blockedByText.message.orEmpty().contains("出口 IP 触发风控限制"))
        assertTrue(CopyAppProtocol.isIpBlockedMessage(blockedByText.message))

        val blockedByCode = CopyAppProtocol.formatCopyLoginError(
            code = 210,
            message = "restricted",
            siteId = SiteId.MANGACOPY,
            displayName = "拷贝漫画",
        )
        assertTrue(blockedByCode is SiteException.Forbidden)
        assertTrue(CopyAppProtocol.isIpBlockedMessage(blockedByCode.message))

        val wrongCreds = CopyAppProtocol.formatCopyLoginError(
            code = 400,
            message = "用户名或密码错误",
            siteId = SiteId.MANGACOPY,
            displayName = "拷贝漫画",
        )
        assertFalse(CopyAppProtocol.isIpBlockedMessage(wrongCreds.message))
    }

    @Test
    fun shouldFallbackToWebLoginSkipsExplicitWrongCredentials() {
        assertFalse(
            CopyAppProtocol.shouldFallbackToWebLogin(
                SiteException.AuthRequired("用户名或密码错误", siteId = SiteId.MANGACOPY),
            ),
        )
        assertFalse(
            CopyAppProtocol.shouldFallbackToWebLogin(
                SiteException.ParseError("密碼錯誤", siteId = SiteId.MANGACOPY),
            ),
        )
        assertTrue(
            CopyAppProtocol.shouldFallbackToWebLogin(
                SiteException.Forbidden(isChallenge = true, message = "风控 210", siteId = SiteId.MANGACOPY),
            ),
        )
        assertTrue(
            CopyAppProtocol.shouldFallbackToWebLogin(
                SiteException.Network("timeout", siteId = SiteId.MANGACOPY),
            ),
        )
    }

    @Test
    fun postCopyWebLoginSucceedsWithFailoverAndRejectsUnpinnedHost() = runBlocking {
        val calledUrls = mutableListOf<String>()
        val client = object : HttpClientAdapter {
            override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
                calledUrls += request.url
                return if (calledUrls.size == 1) {
                    throw SiteException.Network("first host unreachable", siteId = SiteId.MANGACOPY)
                } else {
                    SiteHttpResponse(
                        code = 200,
                        finalUrl = request.url,
                        headers = emptyMap(),
                        body = """{"code":200,"results":{"token":"web-tok-123","nickname":"Tester"}}""".toByteArray(),
                    )
                }
            }
        }

        val (name, token) = CopyAppProtocol.postCopyWebLogin(
            httpClient = client,
            username = "alice",
            password = "secret",
            siteId = SiteId.MANGACOPY,
            displayName = "拷贝漫画",
            json = json,
        )
        assertEquals("Tester", name)
        assertEquals("web-tok-123", token)
        assertEquals(2, calledUrls.size)
        assertTrue(calledUrls.all { it.endsWith("/api/kb/web/login") })

        val rejected = runCatching {
            CopyAppProtocol.postCopyWebLogin(
                httpClient = client,
                username = "alice",
                password = "secret",
                siteId = SiteId.MANGACOPY,
                displayName = "拷贝漫画",
                json = json,
                hosts = listOf("evil.example.com"),
            )
        }.exceptionOrNull()
        assertTrue(rejected is IllegalArgumentException)
    }
}
