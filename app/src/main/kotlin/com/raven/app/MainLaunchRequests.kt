package com.raven.app

import android.content.Intent
import android.os.Bundle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal class MainLaunchRequests : ViewModel() {
    private var pending by mutableStateOf(PendingActions())
    var pendingLauncherShortcut by mutableStateOf<LauncherShortcut?>(null)
    var pendingNavigationRoute: RavenRoute?
        get() = pending.route
        set(route) {
            if (route == null) pending = pending.copy(route = null)
            else stage { it.copy(route = route) }
        }
    var pendingSharedLink: SharedLinkPrompt?
        get() = pending.share
        set(share) {
            if (share == null) pending = pending.copy(share = null)
            else stage { it.copy(share = share) }
        }
    var pendingOpenActiveAudioWork: Boolean
        get() = pending.audio
        set(open) {
            if (!open) pending = pending.copy(audio = false)
            else stage { it.copy(audio = true) }
        }

    private val restored = CompletableDeferred<Unit>()
    private val writes = Mutex()
    private var storage: PendingHostStateStorage? = null
    private lateinit var io: CoroutineDispatcher
    private var restoring: Bundle? = null
    private var prepared: Bundle? = null
    private var preparedState = PendingHostState()
    private var incomingReplay: IntentReplay? = null
    private var lastSaved: Bundle? = null
    private var lastSavedTicket: Bundle? = null
    private var restoredTicket = false

    fun startPersistence(
        store: PendingHostStateStorage,
        saved: Bundle?,
        registry: SiteRegistry,
        ioDispatcher: CoroutineDispatcher,
    ): Boolean {
        if (storage != null) return false
        storage = store
        io = ioDispatcher
        val previous = PendingHostStateStorage.copySavedState(saved)
        val ticket = saved?.getBundle(STATE_LAUNCH_TICKET)
        lastSaved = previous
        lastSavedTicket = ticket
        restoring = saved?.let { source ->
            Bundle().apply {
                previous?.let(::putAll)
                ticket?.let { putBundle(STATE_LAUNCH_TICKET, it) }
                source.getByteArray(STATE_LAUNCH_PROOF)?.let { putByteArray(STATE_LAUNCH_PROOF, it) }
            }
        }
        viewModelScope.launch {
            try {
                if (previous != null || ticket != null) {
                    val checkpoint = withContext(io) { store.restoreCheckpoints(previous, ticket) }
                    if (checkpoint != null) {
                        val snapshot = checkpoint.state
                        prepared = checkpoint.bundle
                        preparedState = snapshot
                        restoredTicket = checkpoint.includedTicket
                        pending = PendingActions(
                            snapshot.route, snapshot.sharedText?.let(registry::sharedLinkPrompt), snapshot.openActiveAudio,
                        )
                    }
                }
                restoring = null
                restored.complete(Unit)
                awaitCancellation()
            } finally {
                withContext(NonCancellable) {
                    writes.withLock {
                        val savedCheckpoint = lastSaved
                        val savedTicket = lastSavedTicket
                        withContext(io) { store.retainCheckpoints(savedCheckpoint, savedTicket) }
                    }
                }
            }
        }
        return true
    }

    fun savePreparedState(outState: Bundle) {
        val loading = restoring
        if (loading != null) {
            outState.putAll(loading)
            return
        }
        val replay = incomingReplay?.takeIf { it.unfinished || it.wasDelivered(pending) }
        lastSavedTicket = replay?.ticket
        if (replay != null) {
            outState.putByteArray(STATE_LAUNCH_PROOF, replay.proof)
            outState.putBundle(STATE_LAUNCH_TICKET, replay.ticket)
        }
        val snapshot = prepared ?: return
        val mask = pending.toSnapshot().matchingMask(preparedState)
        PendingHostStateStorage.writeSavedState(outState, snapshot, mask)
        lastSaved = snapshot.takeIf { mask != 0 }
    }

    fun finishPersistence() {
        lastSaved = null
        lastSavedTicket = null
    }

    fun completeAudioLaunch(route: RavenRoute?) = stage { it.copy(route = route ?: it.route, audio = false) }

    suspend fun prepareNavigation(route: RavenRoute) {
        stage { it.copy(route = route) }.join()
    }

    private fun stage(
        ticket: Bundle? = null,
        onComplete: (Boolean) -> Unit = {},
        update: (PendingActions) -> PendingActions,
    ) = viewModelScope.launch {
        val store = checkNotNull(storage)
        restored.await()
        writes.withLock {
            val candidate = update(pending).toSnapshot()
            val snapshot = try {
                withContext(io) { store.prepare(candidate, ticket) }
            } catch (ce: CancellationException) {
                throw ce
            } catch (error: Exception) {
                RavenLog.w("MainLaunchRequests", "Unable to save pending action: ${error.javaClass.simpleName}")
                null
            }
            // An unavailable keystore must not prevent opening a request in this Activity.
            if (snapshot != null) {
                prepared = snapshot
                preparedState = candidate
            }
            pending = update(pending)
            onComplete(snapshot != null)
            if (snapshot != null) {
                val androidCheckpoint = lastSaved
                val androidTicket = lastSavedTicket
                withContext(io) { store.retainCheckpoints(snapshot, androidCheckpoint, androidTicket) }
            }
        }
    }

    fun handleIncomingIntent(intent: Intent?, siteRegistry: SiteRegistry, saved: Bundle? = null) {
        if (saved?.getBundle(STATE_LAUNCH_TICKET) != null) {
            viewModelScope.launch {
                restored.await()
                if (!restoredTicket) dispatchIntent(intent, siteRegistry, saved)
            }
        } else {
            dispatchIntent(intent, siteRegistry, saved)
        }
    }

    private fun dispatchIntent(intent: Intent?, siteRegistry: SiteRegistry, saved: Bundle?) {
        if (intent == null) return
        val expected = saved?.getByteArray(STATE_LAUNCH_PROOF)
        if (saved != null && expected == null) return

        if (expected == null) {
            LauncherShortcut.fromIntent(intent)?.let { shortcut ->
                pendingLauncherShortcut = shortcut
                return
            }
        }
        val action = mainIncomingAction(intent, expected, siteRegistry) ?: return
        if (expected != null && !MessageDigest.isEqual(expected, action.proof)) return
        val mask = action.update(PendingActions()).toSnapshot().pendingMask
        val replay = IntentReplay(action.proof, PendingHostStateStorage.newTicket(mask), action.update)
        incomingReplay = replay
        stage(ticket = replay.ticket, onComplete = { ready ->
            replay.unfinished = false
            if (ready) {
                action.consume()
                if (incomingReplay === replay) incomingReplay = null
            }
        }, update = action.update)
    }

    private class IntentReplay(val proof: ByteArray, val ticket: Bundle, val update: (PendingActions) -> PendingActions) {
        var unfinished = true
        fun wasDelivered(current: PendingActions): Boolean = current == update(current)
    }

    private companion object {
        const val STATE_LAUNCH_PROOF = "pending_launch_proof"
        const val STATE_LAUNCH_TICKET = "pending_launch_checkpoint"
    }
}

internal fun SiteRegistry.sharedLinkPrompt(text: String): SharedLinkPrompt {
    val matched = resolveLinkFromText(text)
    return SharedLinkPrompt(rawText = text, plugin = matched?.first, resolved = matched?.second)
}

internal suspend fun MainActivity.deliverMediaWhenResumed(
    siteId: SiteId,
    mediaId: String,
    open: () -> Unit,
): Boolean {
    val visible = privateLibrary.current().allowsMedia(siteId, mediaId)
    currentCoroutineContext().ensureActive()
    if (!visible || isFinishing || isDestroyed || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return false
    val lock = appLockCoordinator.state.value
    if (!lock.lockInitialized || lock.isLocked) return false
    open()
    return true
}
