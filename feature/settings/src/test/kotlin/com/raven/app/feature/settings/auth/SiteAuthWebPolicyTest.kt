package com.raven.app.feature.settings.auth

import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SiteAuthWebPolicyTest {
    private val login = "https://login.example"
    private val loginAlias = "https://www.login.example"
    private val target = "https://reader.example"
    private val turnstile = "https://challenges.cloudflare.com"
    private val descriptor = SiteDescriptor(
        id = SiteId.EHENTAI,
        displayName = "Reader",
        primaryKind = MediaKind.PHOTO,
        defaultHost = "reader.example",
    )

    @Test
    fun loginAllowsDeclaredOriginAndTurnstileWithSameOriginForms() {
        val policy = loginPolicy(withTurnstile = true)
        val phase = SiteAuthPhase.FORUM

        assertTrue(policy.allowsMainFrameRequest(phase, "POST", "$login/login"))
        assertTrue(policy.allowsMainFrameRequest(phase, "POST", "$loginAlias/login"))
        assertFalse(policy.allowsMainFrameRequest(phase, "POST", "$target/"))
        assertFalse(policy.allowsMainFrameRequest(phase, "GET", "$turnstile/"))
        assertTrue(policy.allowsResource(phase, "GET", "$login/assets/login.js"))
        assertTrue(policy.allowsResource(phase, "GET", "$turnstile/turnstile/v0/api.js"))
        listOf("about:blank", "about:srcdoc").forEach {
            assertTrue(policy.allowsResource(phase, "GET", it))
            assertFalse(policy.allowsResource(phase, "POST", it))
            assertFalse(policy.allowsMainFrameRequest(phase, "GET", it))
        }
        assertFalse(policy.allowsResource(phase, "GET", "about:srcdoc.evil"))
        assertFalse(policy.allowsResource(phase, "GET", "data:text/html,hello"))
        assertFalse(policy.allowsResource(phase, "GET", "https://cdn.example/login.js"))
        assertFalse(policy.allowsResource(phase, "GET", "https://js.hcaptcha.com/1/api.js"))
        assertFalse(policy.allowsResource(phase, "GET", "$target/"))

        assertEquals(setOf("'self'", turnstile), policy.documentPolicies.cspSources(login, "frame-src"))
        assertEquals(setOf("'self'", turnstile), policy.documentPolicies.cspSources(login, "connect-src"))
        val scriptSources = policy.documentPolicies.cspSources(login, "script-src")
            .filterNot { it.startsWith("'unsafe-") }.toSet()
        assertEquals(setOf("'self'", turnstile), scriptSources)
        assertEquals(setOf("'self'"), policy.documentPolicies.cspSources(loginAlias, "form-action"))
        assertEquals(setOf("'none'"), policy.documentPolicies.cspSources(target, "form-action"))
    }

    @Test
    fun targetAllowsItsOwnResourcesAndRejectsForumAndUndeclaredTurnstile() {
        val policy = loginPolicy(withTurnstile = false)
        val phase = SiteAuthPhase.LOADING_TARGET

        assertTrue(policy.allowsResource(phase, "GET", "$target/assets/reader.js"))
        assertFalse(policy.allowsResource(phase, "GET", "$login/assets/login.js"))
        assertFalse(policy.allowsResource(phase, "GET", "$turnstile/turnstile/v0/api.js"))
        assertFalse(policy.allowsResource(phase, "GET", "about:srcdoc"))
        assertFalse(policy.allowsResource(SiteAuthPhase.FORUM, "GET", "$turnstile/turnstile/v0/api.js"))
        assertEquals(SiteAuthNavigation.FAIL_TARGET, policy.onMainFrameNavigation(phase, "$login/"))
        assertEquals(setOf("'self'"), policy.documentPolicies.cspSources(target, "frame-src"))
    }

    @Test
    fun sameHostLoginWaitsUntilNavigationLeavesLoginPathBeforeAutoAdvancing() {
        val sameHostDescriptor = SiteDescriptor(
            id = SiteId.HANIME1,
            displayName = "Hanime1",
            primaryKind = MediaKind.VIDEO,
            defaultHost = "hanime1.me",
        )
        val policy = SiteAuthPolicy(
            descriptor = sameHostDescriptor,
            loginUrl = "https://hanime1.me/login",
            targetUrl = "https://hanime1.me/",
            allowedHosts = setOf("hanime1.me", "www.hanime1.me", "challenges.cloudflare.com"),
            requiredCookies = setOf("hanime1_session"),
            optionalCookies = setOf("PHPSESSID", "laravel_session", "cf_clearance"),
        )
        val guestCookies = mapOf("hanime1_session" to "guest-session")
        assertTrue(policy.allowsChallenge)
        val script = "https://js.hcaptcha.com/1/api.js"
        assertTrue(policy.allowsResource(SiteAuthPhase.FORUM, "GET", script))
        assertTrue(policy.allowsResource(SiteAuthPhase.FORUM, "POST", "https://api.hcaptcha.com/checksiteconfig"))
        assertFalse(policy.allowsMainFrameRequest(SiteAuthPhase.FORUM, "GET", script))
        assertFalse(policy.allowsResource(SiteAuthPhase.LOADING_TARGET, "GET", script))
        listOf("http://js.hcaptcha.com", "https://evilhcaptcha.com", "https://hcaptcha.com.evil.test", "https://js.hcaptcha.com:444")
            .forEach { assertFalse(policy.allowsResource(SiteAuthPhase.FORUM, "GET", it)) }
        val origin = "https://hanime1.me"
        listOf("script-src", "style-src", "frame-src", "connect-src").forEach { directive ->
            assertTrue("https://*.hcaptcha.com" in policy.documentPolicies.cspSources(origin, directive))
        }
        assertEquals(setOf("'self'"), policy.documentPolicies.cspSources(origin, "form-action"))
        assertFalse(policy.shouldAutoAdvanceFromForum("https://hanime1.me/login", guestCookies))
        assertFalse(policy.shouldAutoAdvanceFromForum("https://hanime1.me/login?redirect=/", guestCookies))
        assertTrue(policy.shouldAutoAdvanceFromForum("https://hanime1.me/", guestCookies))
        assertTrue(policy.hasRequiredIdentity(mapOf("PHPSESSID" to "session")))
        assertTrue(policy.hasRequiredIdentity(mapOf("laravel_session" to "session")))
        assertFalse(policy.hasRequiredIdentity(mapOf("cf_clearance" to "clearance")))
        assertFalse(policy.shouldAutoAdvanceFromForum("https://hanime1.me/", emptyMap()))
    }

    private fun loginPolicy(withTurnstile: Boolean): SiteAuthPolicy = SiteAuthPolicy(
        descriptor = descriptor,
        loginUrl = "$login/login",
        targetUrl = "$target/",
        allowedHosts = buildSet {
            add("login.example")
            add("www.login.example")
            add("reader.example")
            if (withTurnstile) add("challenges.cloudflare.com")
        },
        requiredCookies = setOf("session"),
    )
}

internal fun Map<String, String>.cspSources(origin: String, directive: String): Set<String> =
    getValue(origin).split(';').map(String::trim)
        .single { it.startsWith("$directive ") }.substringAfter(' ').split(' ').toSet()
