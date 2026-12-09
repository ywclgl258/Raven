package com.raven.app

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.security.SoftwareAesGcmVaultCipher
import com.raven.app.core.security.VaultCipher
import com.raven.app.core.sitespi.SiteRegistry
import java.io.File
import java.security.GeneralSecurityException
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PendingHostCheckpointAndroidTest {
    @Test
    fun savingDuringEncryptionKeepsAcceptedShareAndNeverRestoresConsumedShare() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val directory = File(context.cacheDir, "pending-checkpoint-${UUID.randomUUID()}").apply { mkdir() }
        val cipher = SoftwareAesGcmVaultCipher()
        val blockNextWrite = AtomicBoolean(false)
        val encrypting = CountDownLatch(1)
        val continueEncryption = CountDownLatch(1)
        val gatedCipher = object : VaultCipher by cipher {
            override fun encrypt(plaintext: ByteArray, associatedData: ByteArray): ByteArray {
                if (blockNextWrite.getAndSet(false)) {
                    encrypting.countDown()
                    check(continueEncryption.await(10, TimeUnit.SECONDS))
                }
                return cipher.encrypt(plaintext, associatedData)
            }
        }
        val requests = MainLaunchRequests()
        val store = PendingHostStateStorage(directory, gatedCipher)
        val reader = PendingHostStateStorage(directory, cipher)
        val share = "large pending share ".repeat(10_000)
        val route = RavenRoute.Downloads()
        try {
            withContext(Dispatchers.Main) {
                requests.startPersistence(store, null, SiteRegistry(emptyList()), Dispatchers.IO)
                requests.pendingSharedLink = SharedLinkPrompt(share, null, null)
                awaitPending { requests.pendingSharedLink }
                blockNextWrite.set(true)
                requests.pendingNavigationRoute = route
            }
            assertTrue(encrypting.await(10, TimeUnit.SECONDS))
            val savedDuringWrite = withContext(Dispatchers.Main) { Bundle().also(requests::savePreparedState) }
            assertEquals(PendingHostState(sharedText = share), reader.read(savedDuringWrite))
            val savedAfterConsumption = withContext(Dispatchers.Main) {
                requests.pendingSharedLink = null
                continueEncryption.countDown()
                awaitPending { requests.pendingNavigationRoute?.takeIf { it == route } }
                Bundle().also(requests::savePreparedState)
            }
            assertEquals(PendingHostState(route = route), reader.read(savedAfterConsumption))
            assertEquals(PendingHostState(sharedText = share), reader.read(savedDuringWrite))
        } finally {
            continueEncryption.countDown()
            requests.viewModelScope.coroutineContext[Job]?.cancelAndJoin()
            directory.deleteRecursively()
        }
    }

    /**
     * Waits until the pending action becomes observable.
     *
     * `snapshotFlow` keeps a mutable Compose snapshot open for the whole collection. A pending
     * action is published on the main thread, and a write issued from that same thread lands in
     * the open snapshot instead of the global one, so the flow never observes the new value.
     * Polling the property keeps the assertion on the product contract (the action becomes
     * available) instead of on the snapshot notification path.
     */
    private suspend fun <T> awaitPending(read: () -> T?): T = withTimeout(10_000) {
        var value = read()
        while (value == null) {
            delay(10)
            value = read()
        }
        value
    }

    @Test
    fun firstAuthenticatedIntentCanBeRecoveredBeforeEncryptionAndStillOpensWhenEncryptionFails() = runBlocking<Unit> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val directory = File(context.cacheDir, "pending-first-${UUID.randomUUID()}").apply { mkdir() }
        val cipher = SoftwareAesGcmVaultCipher()
        val encrypting = CountDownLatch(1)
        val release = CountDownLatch(1)
        val unavailable = object : VaultCipher by cipher {
            override fun encrypt(plaintext: ByteArray, associatedData: ByteArray): ByteArray {
                encrypting.countDown()
                check(release.await(10, TimeUnit.SECONDS))
                throw GeneralSecurityException("fixture")
            }
        }
        val initial = MainLaunchRequests()
        val recreated = MainLaunchRequests()
        val registry = SiteRegistry(emptyList())
        val route = RavenRoute.Downloads()
        val original = MainActivityIntentContract.createNavigateIntent(context, route)
        try {
            withContext(Dispatchers.Main) {
                initial.startPersistence(PendingHostStateStorage(directory, unavailable), null, registry, Dispatchers.IO)
                initial.handleIncomingIntent(original, registry)
            }
            assertTrue(encrypting.await(10, TimeUnit.SECONDS))
            val snapshot = withContext(Dispatchers.Main) { Bundle().also(initial::savePreparedState) }
            assertNull(PendingHostStateStorage.copySavedState(snapshot))
            assertTrue(original.hasExtra(MainActivityIntentContract.EXTRA_NAVIGATE_ROUTE))
            withContext(Dispatchers.Main) {
                recreated.startPersistence(PendingHostStateStorage(directory, cipher), snapshot, registry, Dispatchers.IO)
                recreated.handleIncomingIntent(Intent(original), registry, snapshot)
                awaitPending { recreated.pendingNavigationRoute?.takeIf { it == route } }
                release.countDown()
                awaitPending { initial.pendingNavigationRoute?.takeIf { it == route } }
            }
        } finally {
            release.countDown()
            initial.viewModelScope.coroutineContext[Job]?.cancelAndJoin()
            recreated.viewModelScope.coroutineContext[Job]?.cancelAndJoin()
            directory.deleteRecursively()
        }
    }

    @Test
    fun warmShareCheckpointSurvivesWhenAndroidRecreatesWithTheOldLaunchIntent() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val directory = File(context.cacheDir, "pending-warm-${UUID.randomUUID()}").apply { mkdir() }
        val cipher = SoftwareAesGcmVaultCipher()
        val encrypting = CountDownLatch(1)
        val release = CountDownLatch(1)
        val delayed = object : VaultCipher by cipher {
            override fun encrypt(plaintext: ByteArray, associatedData: ByteArray): ByteArray {
                encrypting.countDown()
                check(release.await(10, TimeUnit.SECONDS))
                return cipher.encrypt(plaintext, associatedData)
            }
        }
        val initial = MainLaunchRequests()
        val recreated = MainLaunchRequests()
        val registry = SiteRegistry(emptyList())
        val share = "https://gallery.example/accepted-share"
        try {
            withContext(Dispatchers.Main) {
                initial.startPersistence(PendingHostStateStorage(directory, delayed), null, registry, Dispatchers.IO)
                initial.handleIncomingIntent(Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_TEXT, share), registry)
            }
            assertTrue(encrypting.await(10, TimeUnit.SECONDS))
            val saved = withContext(Dispatchers.Main) { Bundle().also(initial::savePreparedState) }
            assertNull(PendingHostStateStorage.copySavedState(saved))
            release.countDown()
            withContext(Dispatchers.Main) {
                awaitPending { initial.pendingSharedLink?.takeIf { it.rawText == share } }
            }
            initial.viewModelScope.coroutineContext[Job]?.cancelAndJoin()
            withContext(Dispatchers.Main) {
                recreated.startPersistence(PendingHostStateStorage(directory, cipher), saved, registry, Dispatchers.IO)
                recreated.handleIncomingIntent(Intent(Intent.ACTION_MAIN), registry, saved)
                val recovered = awaitPending { recreated.pendingSharedLink }
                assertEquals(share, recovered?.rawText)
            }
        } finally {
            release.countDown()
            initial.viewModelScope.coroutineContext[Job]?.cancelAndJoin()
            recreated.viewModelScope.coroutineContext[Job]?.cancelAndJoin()
            directory.deleteRecursively()
        }
    }
}
