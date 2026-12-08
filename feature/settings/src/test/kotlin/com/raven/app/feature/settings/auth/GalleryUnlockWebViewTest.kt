package com.raven.app.feature.settings.auth

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GalleryUnlockWebViewTest {

    private val hosts = setOf("example.com", "www.iwara.tv", "api.iwara.tv", CHALLENGE_HOST)

    @Test
    fun `allows the album site and its www or bare variants`() {
        assertTrue(isAllowedUnlockNavigation("https://example.com/album/abc", hosts))
        assertTrue(isAllowedUnlockNavigation("https://www.example.com/album/abc", hosts))
        assertTrue(isAllowedUnlockNavigation("https://iwara.tv/album/abc", hosts))
        assertTrue(isAllowedUnlockNavigation("https://www.iwara.tv/album/abc", hosts))
    }

    @Test
    fun `allows the cloudflare turnstile host used by the challenge page`() {
        assertTrue(isAllowedUnlockNavigation("https://$CHALLENGE_HOST/cdn-cgi/challenge-platform/x", hosts))
    }

    @Test
    fun `blocks unrelated, lookalike and subdomain hosts`() {
        assertFalse(isAllowedUnlockNavigation("https://evil.com/album/abc", hosts))
        assertFalse(isAllowedUnlockNavigation("https://example.com.evil.com/album", hosts))
        assertFalse(isAllowedUnlockNavigation("https://cdn.example.com/album", hosts))
        assertFalse(isAllowedUnlockNavigation("https://evil.example/album", hosts))
    }

    @Test
    fun `blocks cleartext, non-443 ports, credentials and non-http schemes`() {
        assertFalse(isAllowedUnlockNavigation("http://example.com/album", hosts))
        assertFalse(isAllowedUnlockNavigation("https://example.com:8443/album", hosts))
        assertFalse(isAllowedUnlockNavigation("https://user:pw@example.com/album", hosts))
        assertFalse(isAllowedUnlockNavigation("javascript:alert(1)", hosts))
        assertFalse(isAllowedUnlockNavigation("intent://example.com", hosts))
        assertFalse(isAllowedUnlockNavigation("file:///data/local/tmp/x", hosts))
    }

    @Test
    fun `empty allowlist blocks everything`() {
        assertFalse(isAllowedUnlockNavigation("https://example.com/album", emptySet()))
    }
}
