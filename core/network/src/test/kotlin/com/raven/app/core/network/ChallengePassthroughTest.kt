package com.raven.app.core.network

import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.sitespi.ChallengeSession
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteRequestKind
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChallengePassthroughTest {

    private fun testPlugin(
        id: SiteId,
        host: String,
        mediaHost: String,
        supportsChallenge: Boolean,
    ): SitePlugin = object : SitePlugin {
        override val descriptor = SiteDescriptor(
            id = id,
            displayName = id.value,
            shortName = id.value,
            primaryKind = MediaKind.PHOTO,
            defaultHost = host,
            capabilities = buildSet {
                add(SiteCapability.FEED)
                if (supportsChallenge) add(SiteCapability.CHALLENGE_VERIFICATION)
            },
            networkProfile = SiteNetworkProfile(
                userAgent = "DefaultRavenUA",
                mediaDomains = setOf(mediaHost),
            ),
        )
    }

    @Test
    fun challengeSessionAttachesOnlyClearanceCookieAndUaOnDeclaredSiteAndMediaHosts() {
        val server = MockWebServer()
        server.start()
        try {
            val host = server.hostName
            val challengeSiteId = SiteId("testchallenge")
            val normalSiteId = SiteId("testnormal")
            val registry = SiteRegistry(
                listOf(
                    testPlugin(challengeSiteId, host = "origin.example", mediaHost = host, supportsChallenge = true),
                    testPlugin(normalSiteId, host = "normal.example", mediaHost = host, supportsChallenge = false),
                ),
            )
            val store = InMemorySiteSessionStore().apply {
                saveChallengeSession(
                    challengeSiteId,
                    ChallengeSession(clearanceCookie = "clear-123", userAgent = "ExactWebViewUA/1.0", updatedAt = 1L),
                )
                saveChallengeSession(
                    normalSiteId,
                    ChallengeSession(clearanceCookie = "should-not-send", userAgent = "OtherUA", updatedAt = 1L),
                )
            }

            val imageClient = OkHttpClient.Builder()
                .addInterceptor(SiteRequestHeaderInterceptor(SiteRequestKind.IMAGE, { registry }, { store }))
                .addNetworkInterceptor(CrossHostCredentialGuardInterceptor { registry })
                .build()

            // 1. Challenge-capable site hitting its media host receives ONLY cf_clearance + matching UA,
            //    and any accidental Authorization / account cookie is scrubbed by CrossHostCredentialGuardInterceptor.
            server.enqueue(MockResponse().setResponseCode(200).setBody("ok"))
            val req1 = Request.Builder()
                .url(server.url("/pic/1/md.avif"))
                .header("Authorization", "Bearer leaked-secret")
                .header("Cookie", "session_id=account-secret")
                .tag(
                    SiteRequestTag::class.java,
                    SiteRequestTag(
                        siteId = challengeSiteId,
                        siteRequest = SiteHttpRequest(
                            url = server.url("/pic/1/md.avif").toString(),
                            siteId = challengeSiteId,
                            kind = SiteRequestKind.IMAGE,
                        ),
                    ),
                )
                .build()
            imageClient.newCall(req1).execute().close()
            val recorded1 = server.takeRequest()
            assertEquals("ExactWebViewUA/1.0", recorded1.getHeader("User-Agent"))
            assertEquals("cf_clearance=clear-123", recorded1.getHeader("Cookie"))
            assertNull(recorded1.getHeader("Authorization"))

            // 2. Site WITHOUT CHALLENGE_VERIFICATION never receives cf_clearance on its media host.
            server.enqueue(MockResponse().setResponseCode(200).setBody("ok"))
            val req2 = Request.Builder()
                .url(server.url("/pic/2/md.avif"))
                .tag(
                    SiteRequestTag::class.java,
                    SiteRequestTag(
                        siteId = normalSiteId,
                        siteRequest = SiteHttpRequest(
                            url = server.url("/pic/2/md.avif").toString(),
                            siteId = normalSiteId,
                            kind = SiteRequestKind.IMAGE,
                        ),
                    ),
                )
                .build()
            imageClient.newCall(req2).execute().close()
            val recorded2 = server.takeRequest()
            assertEquals("DefaultRavenUA", recorded2.getHeader("User-Agent"))
            assertNull(recorded2.getHeader("Cookie"))
        } finally {
            server.shutdown()
        }
    }
}
