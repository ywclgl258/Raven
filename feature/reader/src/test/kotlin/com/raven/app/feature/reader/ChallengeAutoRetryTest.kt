package com.raven.app.feature.reader

import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.ChallengeSession
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ChallengeAutoRetryTest {
    private val store = InMemorySiteSessionStore()
    private val site = SiteId.FOAMGIRL
    private val session = ChallengeSession("verified", "Browser", issuingOrigin = "https://foamgirl.net")

    @Test
    fun onlyAFreshValidChallengeForTheActiveSiteRetriesOnce() = runTest {
        store.saveChallengeSession(site, session)
        val failedAt = store.challengeEpoch(site)
        var retries = 0
        launch {
            store.awaitChallengePass(site, failedAt)
            retries++
        }
        advanceTimeBy(300)
        store.clearChallengeSession(site)
        store.saveChallengeSession(SiteId.BUONDUA, session.copy(issuingOrigin = "https://buondua.com"))
        advanceTimeBy(300)
        assertEquals(0, retries)
        repeat(2) { store.saveChallengeSession(site, session) }
        advanceTimeBy(300)
        store.saveChallengeSession(site, session)
        advanceTimeBy(300)
        assertEquals(1, retries)
        assertFalse(store.hasSession(site))
    }

    @Test
    fun leavingAnAlbumCancelsItsPendingRetry() = runTest {
        val pending = launch {
            store.awaitChallengePass(site, store.challengeEpoch(site))
            error("A closed gallery must never reload")
        }
        advanceTimeBy(300)
        pending.cancel()
        store.saveChallengeSession(site, session)
        advanceTimeBy(300)
    }
}
