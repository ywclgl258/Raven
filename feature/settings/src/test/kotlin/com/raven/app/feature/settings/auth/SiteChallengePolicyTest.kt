package com.raven.app.feature.settings.auth

import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SiteChallengePolicyTest {
    private val descriptor = SiteDescriptor(
        id = SiteId.COSERSLOVE,
        displayName = "Cosers爱",
        shortName = "CosersLove",
        primaryKind = MediaKind.PHOTO,
        defaultHost = "coserslove.com",
        capabilities = setOf(SiteCapability.FEED, SiteCapability.CHALLENGE_VERIFICATION),
    )

    @Test
    fun enforcesHttpsOfficialHostWhitelistAndExtractsOnlyClearanceCookie() {
        val policy = SiteChallengePolicy(descriptor, requestedTargetUrl = "https://coserslove.com/album/abc")
        assertTrue(SiteChallengePolicy.supportsChallenge(descriptor))
        assertEquals("https://coserslove.com/album/abc", policy.startUrl)

        assertTrue(policy.allowsMainFrameRequest("GET", "https://coserslove.com/"))
        assertTrue(policy.allowsMainFrameRequest("POST", "https://coserslove.com/cdn-cgi/challenge-platform"))
        assertFalse(policy.allowsMainFrameRequest("GET", "http://coserslove.com/"))
        assertFalse(policy.allowsMainFrameRequest("GET", "https://evil.example/"))

        val fallbackPolicy = SiteChallengePolicy(descriptor, requestedTargetUrl = "https://evil.example/phish")
        assertEquals("https://coserslove.com/", fallbackPolicy.startUrl)

        val extracted = policy.extractClearanceCookie(
            listOf("PHPSESSID=secret-account; cf_clearance=token-999; ipb_member_id=42"),
        )
        assertEquals("token-999", extracted)

        assertNull(policy.extractClearanceCookie(listOf("PHPSESSID=secret-account; ipb_pass_hash=abc")))
    }

    @Test
    fun limitsChallengeFramesAndRequestsToTheSiteAndTurnstile() {
        val policy = SiteChallengePolicy(descriptor)
        val site = "https://coserslove.com"
        val turnstile = "https://challenges.cloudflare.com"

        assertTrue(policy.allowsResource("GET", "$site/cdn-cgi/challenge-platform"))
        assertTrue(policy.allowsResource("GET", "$turnstile/turnstile/v0/api.js"))
        assertFalse(policy.allowsMainFrameRequest("GET", "$turnstile/"))
        assertFalse(policy.allowsResource("GET", "https://cdn.example/"))
        assertFalse(policy.allowsResource("GET", "$turnstile:8443/"))
        assertFalse(policy.allowsResource("GET", "https://other.challenges.cloudflare.com/"))

        assertEquals(setOf("'self'", turnstile), policy.documentPolicies.cspSources(site, "frame-src"))
        assertEquals(setOf("'self'"), policy.documentPolicies.cspSources(site, "form-action"))
        assertEquals(setOf("'self'"), policy.documentPolicies.cspSources(turnstile, "frame-src"))
    }
}
