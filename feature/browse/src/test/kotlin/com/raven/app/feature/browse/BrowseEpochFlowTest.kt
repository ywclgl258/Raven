package com.raven.app.feature.browse

import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.AuthProvider
import com.raven.app.core.sitespi.ChallengeSession
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.SitePlugin
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowseEpochFlowTest {

    private val challengeSite = SiteId("challenge-test")

    private val challengePlugin = object : SitePlugin {
        override val descriptor = SiteDescriptor(
            id = challengeSite,
            displayName = "ChallengeTest",
            primaryKind = MediaKind.PHOTO,
            defaultHost = "challenge.example.test",
            capabilities = setOf(SiteCapability.CHALLENGE_VERIFICATION),
        )
        override val authProvider: AuthProvider = AuthProvider.None
    }

    @Test
    fun challengeOnlySiteReloadsAfterVerification() = runTest {
        val store = InMemorySiteSessionStore()
        val emissions = mutableListOf<Long>()
        coroutineScope {
            val job = launch { store.browseEpochFlow(challengePlugin).collect { emissions += it } }
            yield()
            store.saveChallengeSession(
                challengeSite,
                ChallengeSession(clearanceCookie = "cf", userAgent = "ua", issuingOrigin = "https://challenge.example.test/"),
            )
            yield()
            job.cancel()
        }
        // First value is the initial epoch; the saved session must produce a fresh, larger value
        // and stay strictly equal to the synchronous browseEpoch() read.
        assertTrue("expected >= 2 emissions, got $emissions", emissions.size >= 2)
        assertEquals(0L, emissions.first())
        assertEquals(emissions.sorted(), emissions)
        assertEquals(store.browseEpoch(challengePlugin), emissions.last())
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun dualCredentialAndChallengePluginKeepsEpochAndFlowAligned() = runTest {
        val store = InMemorySiteSessionStore()
        val dualPlugin = object : SitePlugin {
            override val descriptor = SiteDescriptor(
                id = SiteId.HANIME1,
                displayName = "Hanime1",
                primaryKind = MediaKind.VIDEO,
                defaultHost = "hanime1.me",
                capabilities = setOf(SiteCapability.AUTH, SiteCapability.CHALLENGE_VERIFICATION),
            )
            override val authProvider: AuthProvider = object : AuthProvider {
                override val mode = com.raven.app.core.sitespi.AuthMode.FormCredentials
            }
        }
        val emissions = mutableListOf<Long>()
        val job = launch { store.browseEpochFlow(dualPlugin).collect { emissions += it } }
        runCurrent()
        assertEquals(0L, store.browseEpoch(dualPlugin))

        store.saveChallengeSession(
            SiteId.HANIME1,
            ChallengeSession(clearanceCookie = "cf", userAgent = "ua", issuingOrigin = "https://hanime1.me/"),
        )
        runCurrent()
        assertEquals(1L, store.browseEpoch(dualPlugin))

        store.saveCookies(SiteId.HANIME1, mapOf("hanime1_session" to "s1"))
        runCurrent()
        assertEquals(2L, store.browseEpoch(dualPlugin))
        job.cancel()

        assertEquals(listOf(0L, 1L, 2L), emissions)
        assertEquals(store.browseEpoch(dualPlugin), emissions.last())
    }

    @Test
    fun pluginWithoutCredentialsOrChallengeEmitsConstant() = runTest {
        val store = InMemorySiteSessionStore()
        val plain = object : SitePlugin {
            override val descriptor = SiteDescriptor(
                id = SiteId.FOURKHD,
                displayName = "4KHD",
                primaryKind = MediaKind.PHOTO,
                defaultHost = "4khd.com",
            )
        }
        assertEquals(0L, store.browseEpoch(plain))
        assertEquals(0L, store.browseEpoch(null))
    }
}
