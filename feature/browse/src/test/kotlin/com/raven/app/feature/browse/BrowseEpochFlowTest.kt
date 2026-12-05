package com.raven.app.feature.browse

import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.AuthProvider
import com.raven.app.core.sitespi.ChallengeSession
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.SitePlugin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowseEpochFlowTest {

    private val challengeSite = SiteId.COSERSLOVE

    private val challengePlugin = object : SitePlugin {
        override val descriptor = SiteDescriptor(
            id = challengeSite,
            displayName = "CosersLove",
            primaryKind = MediaKind.PHOTO,
            defaultHost = "coserslove.com",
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
                ChallengeSession(clearanceCookie = "cf", userAgent = "ua", issuingOrigin = "https://coserslove.com/"),
            )
            yield()
            job.cancel()
        }
        // First value is the initial epoch; the saved session must produce a fresh, larger value.
        assertTrue("expected >= 2 emissions, got $emissions", emissions.size >= 2)
        assertEquals(0L, emissions.first())
        assertEquals(emissions.sorted(), emissions)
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
