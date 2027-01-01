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
        id = SiteId("challenge-gallery"),
        displayName = "Gallery Fixture",
        shortName = "Gallery",
        primaryKind = MediaKind.PHOTO,
        defaultHost = "gallery.example",
        capabilities = setOf(SiteCapability.FEED, SiteCapability.CHALLENGE_VERIFICATION),
    )

    @Test
    fun enforcesHttpsOfficialHostWhitelistAndExtractsOnlyClearanceCookie() {
        val policy = SiteChallengePolicy(descriptor, requestedTargetUrl = "https://gallery.example/album/abc")
        assertTrue(SiteChallengePolicy.supportsChallenge(descriptor))
        assertEquals("https://gallery.example/album/abc", policy.startUrl)

        assertTrue(policy.allowsMainFrameRequest("GET", "https://gallery.example/"))
        assertTrue(policy.allowsMainFrameRequest("POST", "https://gallery.example/cdn-cgi/challenge-platform"))
        assertFalse(policy.allowsMainFrameRequest("GET", "http://gallery.example/"))
        assertFalse(policy.allowsMainFrameRequest("GET", "https://evil.example/"))

        val fallbackPolicy = SiteChallengePolicy(descriptor, requestedTargetUrl = "https://evil.example/phish")
        assertEquals("https://gallery.example/", fallbackPolicy.startUrl)

        val extracted = policy.extractClearanceCookie(
            listOf("PHPSESSID=secret-account; cf_clearance=token-999; ipb_member_id=42"),
        )
        assertEquals("token-999", extracted)

        assertNull(policy.extractClearanceCookie(listOf("PHPSESSID=secret-account; ipb_pass_hash=abc")))
    }

    @Test
    fun limitsChallengeFramesAndRequestsToTheSiteAndTurnstile() {
        val policy = SiteChallengePolicy(descriptor)
        val site = "https://gallery.example"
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

    @Test
    fun allowsReadOnlySameSiteMediaHostsForChallengePreviews() {
        val mediaDescriptor = descriptor.copy(
            networkProfile = descriptor.networkProfile.copy(mediaDomains = setOf("img.gallery.example")),
        )
        val policy = SiteChallengePolicy(mediaDescriptor)
        val media = "https://img.gallery.example"

        assertTrue(policy.allowsResource("GET", "$media/pic/a/b/md.avif"))
        assertTrue(policy.allowsResource("HEAD", "$media/pic/a/b/xl.avif"))
        assertFalse(policy.allowsResource("POST", "$media/pic/a/b/md.avif"))
        assertFalse(policy.allowsMainFrameRequest("GET", "$media/pic/a/b/md.avif"))
        assertEquals(
            setOf("'self'", "data:", "blob:", media),
            policy.documentPolicies.cspSources("https://gallery.example", "img-src"),
        )
    }

    @Test
    fun autoSaveProbeRequiresACleanNonChallengePage() {
        assertTrue(ChallengeAutoSaveProbe.isClean("Starlight Photobook", hasChallengeForm = false, hasTurnstile = false))
        assertFalse(ChallengeAutoSaveProbe.isClean("Just a moment...", hasChallengeForm = false, hasTurnstile = false))
        assertFalse(ChallengeAutoSaveProbe.isClean("请稍候…", hasChallengeForm = false, hasTurnstile = false))
        assertFalse(ChallengeAutoSaveProbe.isClean("請稍候…", hasChallengeForm = false, hasTurnstile = false))
        assertFalse(ChallengeAutoSaveProbe.isClean("正在验证您的浏览器", hasChallengeForm = false, hasTurnstile = false))
        assertFalse(ChallengeAutoSaveProbe.isClean("Checking your browser", hasChallengeForm = false, hasTurnstile = false))
        assertFalse(ChallengeAutoSaveProbe.isClean("Album", hasChallengeForm = true, hasTurnstile = false))
        assertFalse(ChallengeAutoSaveProbe.isClean("Album", hasChallengeForm = false, hasTurnstile = true))
        assertFalse(ChallengeAutoSaveProbe.isClean("   ", hasChallengeForm = false, hasTurnstile = false))
    }

    @Test
    fun hardBlockProbeDetectsCloudflareBlockPagesOnlyWithoutInteractiveWidgets() {
        assertTrue(
            ChallengeAutoSaveProbe.isHardBlocked(
                title = "Attention Required! | Cloudflare",
                bodySnippet = "Sorry, you have been blocked\nYou are unable to access hanime1.me",
                hasChallengeForm = false,
                hasTurnstile = false,
            ),
        )
        assertTrue(
            ChallengeAutoSaveProbe.isHardBlocked(
                title = "",
                bodySnippet = "Sorry, you have been blocked. Cloudflare Ray ID: 123abc",
                hasChallengeForm = false,
                hasTurnstile = false,
            ),
        )
        assertTrue(
            ChallengeAutoSaveProbe.isHardBlocked(
                title = "",
                bodySnippet = "Error 1020 Access denied Cloudflare",
                hasChallengeForm = false,
                hasTurnstile = false,
            ),
        )
        assertFalse(
            ChallengeAutoSaveProbe.isHardBlocked(
                title = "Attention Required! | Cloudflare",
                bodySnippet = "Sorry, you have been blocked\nYou are unable to access hanime1.me",
                hasChallengeForm = false,
                hasTurnstile = true,
            ),
        )
        assertFalse(
            ChallengeAutoSaveProbe.isHardBlocked(
                title = "Attention Required! | Cloudflare",
                bodySnippet = "Sorry, you have been blocked\nYou are unable to access hanime1.me",
                hasChallengeForm = true,
                hasTurnstile = false,
            ),
        )
        assertFalse(
            ChallengeAutoSaveProbe.isHardBlocked(
                title = "Just a moment...",
                bodySnippet = "Checking your browser before accessing hanime1.me",
                hasChallengeForm = false,
                hasTurnstile = false,
            ),
        )
        assertFalse(
            ChallengeAutoSaveProbe.isHardBlocked(
                title = "Hanime1",
                bodySnippet = "Powered by Cloudflare",
                hasChallengeForm = false,
                hasTurnstile = false,
            ),
        )
        assertFalse(
            ChallengeAutoSaveProbe.isHardBlocked(
                title = "Forbidden",
                bodySnippet = "Access denied",
                hasChallengeForm = false,
                hasTurnstile = false,
            ),
        )
    }

    @Test
    fun completeChallengeTransactionFlushesAndReleasesVisibleGateBeforeSavingSession() {
        val events = mutableListOf<String>()
        ChallengeWebSessionGate.visibleActive = true
        try {
            completeChallengeTransaction(
                flushCookies = {
                    events += "flush"
                    throw RuntimeException("cookie flush failed")
                },
                releaseVisibleBrowser = {
                    events += "release"
                    ChallengeWebSessionGate.visibleActive = false
                },
                saveSession = {
                    assertFalse(ChallengeWebSessionGate.visibleActive)
                    events += "save"
                },
                finishSuccess = {
                    events += "finish"
                },
            )
            assertEquals(listOf("flush", "release", "save", "finish"), events)
        } finally {
            ChallengeWebSessionGate.visibleActive = false
        }
    }

    @Test
    fun manualClearanceImportAcceptsOnlySafeSiteClearanceCookie() {
        val policy = SiteChallengePolicy(descriptor)
        assertEquals("cf-token-abc.123-xyz", policy.extractManualClearance("cf-token-abc.123-xyz"))
        assertEquals(
            "tok-1",
            policy.extractManualClearance("Cookie: PHPSESSID=secret; cf_clearance=tok-1; ipb_member_id=42"),
        )
        val futureEpoch = (System.currentTimeMillis() / 1000L) + 3600L
        val jsonExport = """
            [
              {"domain": ".gallery.example", "name": "PHPSESSID", "value": "secret", "path": "/", "expirationDate": $futureEpoch},
              {"domain": ".evil.example", "name": "cf_clearance", "value": "wrong-host", "path": "/", "expirationDate": $futureEpoch},
              {"domain": ".gallery.example", "name": "cf_clearance", "value": "json-token", "path": "/", "expirationDate": $futureEpoch}
            ]
        """.trimIndent()
        assertEquals("json-token", policy.extractManualClearance(jsonExport, fromFile = true))
        val netscapeExport = """
            # Netscape HTTP Cookie File
            #HttpOnly_.gallery.example	TRUE	/	TRUE	$futureEpoch	cf_clearance	netscape-token
            .gallery.example	TRUE	/	TRUE	$futureEpoch	PHPSESSID	secret
        """.trimIndent()
        assertEquals("netscape-token", policy.extractManualClearance(netscapeExport, fromFile = true))
        assertNull(policy.extractManualClearance("PHPSESSID=secret"))
        assertNull(policy.extractManualClearance("bad token with space"))
        assertNull(policy.extractManualClearance("cf-token-abc.123-xyz", fromFile = true))
    }

    @Test
    fun sanitizeManualUserAgentValidatesAndFallsBack() {
        assertEquals("DefaultUA/1.0", SiteChallengePolicy.sanitizeManualUserAgent("   ", "DefaultUA/1.0"))
        assertEquals("CustomUA/2.0", SiteChallengePolicy.sanitizeManualUserAgent("  CustomUA/2.0  ", "DefaultUA/1.0"))
        assertNull(SiteChallengePolicy.sanitizeManualUserAgent("Bad\r\nUA", "DefaultUA/1.0"))
        assertNull(SiteChallengePolicy.sanitizeManualUserAgent("a".repeat(513), "DefaultUA/1.0"))
    }

    @Test
    fun sanitizeWebViewUserAgentStripsWvAndVersionMarkersWhileKeepingChromeVersion() {
        val wvUa = "Mozilla/5.0 (Linux; Android 14; Pixel 8 Build/AP2A; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/134.0.0.0 Mobile Safari/537.36"
        assertEquals(
            "Mozilla/5.0 (Linux; Android 14; Pixel 8 Build/AP2A) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Mobile Safari/537.36",
            sanitizeWebViewUserAgent(wvUa),
        )
        val chromeUa = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Mobile Safari/537.36"
        assertEquals(chromeUa, sanitizeWebViewUserAgent(chromeUa))
        assertEquals("", sanitizeWebViewUserAgent("   "))
    }

    @Test
    fun parseWebViewChromeVersionFlagsOutdatedMajorVersions() {
        val oldInfo = parseWebViewChromeVersion(
            "Mozilla/5.0 (Linux; Android 12; Pixel 6; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/119.0.6045.193 Mobile Safari/537.36",
        )
        assertEquals(WebViewVersionInfo("119.0.6045.193", 119), oldInfo)
        assertTrue(oldInfo!!.isOutdated)

        val currentInfo = parseWebViewChromeVersion(
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.6099.43 Mobile Safari/537.36",
        )
        assertEquals(WebViewVersionInfo("120.0.6099.43", 120), currentInfo)
        assertFalse(currentInfo!!.isOutdated)

        assertNull(parseWebViewChromeVersion("Mozilla/5.0 AppleWebKit/537.36 Safari/537.36"))
        assertNull(parseWebViewChromeVersion(""))
    }

    @Test
    fun challengePolicyAllowsMirrorHostsAndRejectsUnrelatedHosts() {
        val mirrorDescriptor = descriptor.copy(
            defaultHost = "hanime1.me",
            mirrorHosts = listOf("hanimeone.me"),
        )
        val policy = SiteChallengePolicy(mirrorDescriptor, requestedTargetUrl = "https://hanimeone.me/watch?v=1")
        assertEquals("https://hanimeone.me/watch?v=1", policy.startUrl)
        assertTrue(policy.allowsMainFrameRequest("GET", "https://hanime1.me/"))
        assertTrue(policy.allowsMainFrameRequest("GET", "https://hanimeone.me/"))
        assertFalse(policy.allowsMainFrameRequest("GET", "https://evil.example/"))

        val futureEpoch = (System.currentTimeMillis() / 1000L) + 3600L
        val jsonExport = """
            [
              {"domain": ".hanime1.me", "name": "cf_clearance", "value": "primary-token", "path": "/", "expirationDate": $futureEpoch},
              {"domain": ".hanimeone.me", "name": "cf_clearance", "value": "mirror-token", "path": "/", "expirationDate": $futureEpoch},
              {"domain": ".evil.example", "name": "cf_clearance", "value": "bad-token", "path": "/", "expirationDate": $futureEpoch}
            ]
        """.trimIndent()
        assertTrue(policy.extractManualClearance(jsonExport, fromFile = true) in setOf("primary-token", "mirror-token"))

        val onlyMirrorJson = """
            [
              {"domain": ".hanimeone.me", "name": "cf_clearance", "value": "mirror-only-token", "path": "/", "expirationDate": $futureEpoch},
              {"domain": ".evil.example", "name": "cf_clearance", "value": "bad-token", "path": "/", "expirationDate": $futureEpoch}
            ]
        """.trimIndent()
        assertEquals("mirror-only-token", policy.extractManualClearance(onlyMirrorJson, fromFile = true))

        val unrelatedOnlyJson = """
            [
              {"domain": ".evil.example", "name": "cf_clearance", "value": "bad-token", "path": "/", "expirationDate": $futureEpoch}
            ]
        """.trimIndent()
        assertNull(policy.extractManualClearance(unrelatedOnlyJson, fromFile = true))
    }
}
