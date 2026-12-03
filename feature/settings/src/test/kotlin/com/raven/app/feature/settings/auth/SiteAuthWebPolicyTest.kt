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
        assertFalse(policy.allowsResource(phase, "GET", "https://cdn.example/login.js"))
        assertFalse(policy.allowsResource(phase, "GET", "$target/"))

        assertEquals(setOf("'self'", turnstile), policy.documentPolicies.cspSources(login, "frame-src"))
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
        assertFalse(policy.allowsResource(SiteAuthPhase.FORUM, "GET", "$turnstile/turnstile/v0/api.js"))
        assertEquals(SiteAuthNavigation.FAIL_TARGET, policy.onMainFrameNavigation(phase, "$login/"))
        assertEquals(setOf("'self'"), policy.documentPolicies.cspSources(target, "frame-src"))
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
