package com.raven.app.feature.settings

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.SystemClock
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.security.PinAttemptState
import com.raven.app.core.security.PinVerifyResult
import com.raven.app.core.security.PrivacyLockStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Process-scoped state for Raven's PIN / biometric app lock.
 *
 * Survives Activity configuration changes (rotation) and internal Activity transitions
 * (`MainActivity` <-> `PlayerActivity` <-> `SiteAuthActivity`), while ensuring cold start
 * waits for the first real [AppSettings] emission before deciding lock status.
 */
data class AppLockSessionState(
    val isLocked: Boolean = false,
    val lockInitialized: Boolean = false,
    val failedAttempts: Int = 0,
    val lockoutUntilElapsedMs: Long = 0L,
    val errorMessage: String? = null,
    val isVerifying: Boolean = false,
    val isDecoySession: Boolean = false,
    val safeCoverMode: Boolean = false,
    internal val sessionRevision: Long = 0L,
    internal val requiresPrimaryUnlock: Boolean = false,
) {
    val allowsOwnerAccess: Boolean
        get() = lockInitialized && !isLocked && !isDecoySession
}

class AppLockSessionCoordinator(
    private val privacyLockStore: PrivacyLockStore,
    private val dispatchers: AppDispatchers,
    private val elapsedRealtimeMs: () -> Long = SystemClock::elapsedRealtime,
    private val wallClockMs: () -> Long = System::currentTimeMillis,
) {
    private val _state = MutableStateFlow(AppLockSessionState())
    val state: StateFlow<AppLockSessionState> = _state.asStateFlow()

    private val verifyMutex = Mutex()
    @Volatile private var latestSettings: AppSettings? = null
    private var lastBackgroundElapsedMs: Long = 0L
    private var startedActivityCount: Int = 0
    private var lifecycleAttached: Boolean = false

    fun attach(application: Application, onForegroundChanged: (Boolean) -> Unit = {}) {
        if (lifecycleAttached) return
        lifecycleAttached = true
        application.registerActivityLifecycleCallbacks(
            object : Application.ActivityLifecycleCallbacks {
                override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
                override fun onActivityResumed(activity: Activity) {
                    if (!activity.isInPictureInPictureMode) onForegroundChanged(true)
                }

                override fun onActivityPaused(activity: Activity) = Unit
                override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
                override fun onActivityDestroyed(activity: Activity) = Unit

                override fun onActivityStarted(activity: Activity) {
                    val wasBackgrounded = startedActivityCount == 0
                    startedActivityCount += 1
                    if (wasBackgrounded && !activity.isChangingConfigurations) {
                        onAppForegrounded(elapsedRealtimeMs())
                        onForegroundChanged(true)
                    }
                }

                override fun onActivityStopped(activity: Activity) {
                    startedActivityCount = (startedActivityCount - 1).coerceAtLeast(0)
                    if (startedActivityCount == 0 && !activity.isChangingConfigurations) {
                        onForegroundChanged(false)
                        onAppBackgrounded(elapsedRealtimeMs())
                    }
                }
            },
        )
    }

    fun onSettingsLoaded(settings: AppSettings) {
        latestSettings = settings
        val hasPin = privacyLockStore.hasPin()
        val enabled = hasPin && settings.permitsPinLock()
        val recovery = enabled && !settings.appLockEnabled
        val attempts = if (hasPin && !_state.value.lockInitialized) {
            privacyLockStore.attemptState(wallClockMs())
        } else null
        val now = elapsedRealtimeMs()
        _state.update { current ->
            val enteringRecovery = recovery && !current.requiresPrimaryUnlock
            val next = current.copy(
                lockInitialized = true,
                isLocked = enabled && (!current.lockInitialized || current.isLocked || enteringRecovery),
                isDecoySession = enabled && !recovery && current.isDecoySession,
                requiresPrimaryUnlock = recovery,
            )
            current.withRevision(when {
                !hasPin -> next.withAttempts(PinAttemptState(), now)
                attempts != null -> next.withAttempts(attempts, now)
                else -> next
            })
        }
    }

    /** Delay before the app re-locks in the background, or null when no PIN lock is active. */
    fun backgroundLockTimeoutMillis(): Long? {
        val settings = latestSettings ?: return null
        if (!settings.permitsPinLock() || !privacyLockStore.hasPin()) return null
        return settings.appLockTimeoutSeconds.coerceAtLeast(0) * 1_000L
    }

    fun onAppForegrounded(nowElapsedMs: Long = elapsedRealtimeMs()) {
        val bgAt = lastBackgroundElapsedMs
        lastBackgroundElapsedMs = 0L
        if (bgAt <= 0L) return
        val timeoutMs = backgroundLockTimeoutMillis() ?: return
        if (nowElapsedMs - bgAt >= timeoutMs) {
            _state.update { it.withRevision(it.copy(isLocked = true)) }
        }
    }

    private fun AppSettings.permitsPinLock(): Boolean = appLockEnabled || !appLockExplicitlyDisabled

    fun onAppBackgrounded(nowElapsedMs: Long = elapsedRealtimeMs()) {
        lastBackgroundElapsedMs = nowElapsedMs
    }

    suspend fun verifyPin(candidate: String, nowElapsedMs: Long = elapsedRealtimeMs()): Boolean =
        verifyCandidate(candidate, unlockApp = true, nowElapsedMs = nowElapsedMs)

    internal suspend fun verifyPrimaryPin(candidate: String): Boolean =
        verifyCandidate(candidate, unlockApp = false, elapsedRealtimeMs())

    private suspend fun verifyCandidate(candidate: String, unlockApp: Boolean, nowElapsedMs: Long): Boolean {
        val revision = _state.value.sessionRevision
        return verifyMutex.withLock {
            val snapshot = _state.value
            if (snapshot.sessionRevision != revision || !snapshot.lockInitialized || snapshot.isLocked != unlockApp) {
                return@withLock false
            }
            _state.update { it.copy(isVerifying = true, errorMessage = if (unlockApp) null else it.errorMessage) }
            try {
                val (result, attempts) = withContext(dispatchers.default) {
                    val wallNow = wallClockMs()
                    val persisted = privacyLockStore.attemptState(wallNow)
                    if (persisted.remainingLockoutMs > 0L) return@withContext PinVerifyResult.INVALID to persisted

                    val verified = privacyLockStore.verifyPinWithResult(candidate)
                    when {
                        verified == PinVerifyResult.MAIN -> {
                            privacyLockStore.clearAttempts()
                            verified to PinAttemptState()
                        }
                        // A guest unlock leaves prior guesses on the primary PIN on record.
                        verified == PinVerifyResult.DECOY && unlockApp && !snapshot.requiresPrimaryUnlock ->
                            verified to persisted
                        else -> PinVerifyResult.INVALID to privacyLockStore.registerFailedAttempt(
                            nowMs = wallNow,
                            maxAttempts = MAX_PIN_ATTEMPTS,
                            lockoutDurationMs = LOCKOUT_DURATION_MS,
                        )
                    }
                }
                val verified = result != PinVerifyResult.INVALID
                val observedAt = maxOf(nowElapsedMs, elapsedRealtimeMs())
                val previous = _state.getAndUpdate { current ->
                    val next = current.withAttempts(attempts, observedAt)
                    if (current.sessionRevision == revision && unlockApp && verified) {
                        val decoy = result == PinVerifyResult.DECOY
                        current.withRevision(next.copy(
                            isLocked = false,
                            isDecoySession = decoy,
                            safeCoverMode = current.safeCoverMode || decoy,
                        ))
                    } else next
                }
                verified && previous.sessionRevision == revision
            } finally {
                _state.update { it.copy(isVerifying = false) }
            }
        }
    }

    suspend fun onLockoutExpired() = verifyMutex.withLock {
        val now = elapsedRealtimeMs()
        if (_state.value.lockoutUntilElapsedMs !in 1..now) return@withLock
        val attempts = withContext(dispatchers.default) { privacyLockStore.attemptState(wallClockMs()) }
        _state.update { it.withAttempts(attempts, now) }
    }

    fun onBiometricUnlocked() {
        _state.update { current ->
            if (current.lockInitialized && current.isLocked) {
                current.withRevision(current.copy(isLocked = false, errorMessage = null, isDecoySession = false))
            } else current
        }
    }

    fun setSafeCoverMode(enabled: Boolean) {
        _state.update { current ->
            // In decoy session safe cover blur remains enforced so decoy view never leaks covers.
            val effective = if (current.isDecoySession) true else enabled
            current.copy(safeCoverMode = effective)
        }
    }

    fun onBiometricError(message: String?) {
        val clean = message?.trim()?.takeIf { it.isNotEmpty() } ?: return
        _state.update { it.copy(errorMessage = clean) }
    }

    internal fun lockoutSecondsRemaining(): Long =
        ((_state.value.lockoutUntilElapsedMs - elapsedRealtimeMs()).coerceAtLeast(0L) + 999L) / 1_000L

    private fun AppLockSessionState.withAttempts(attempts: PinAttemptState, now: Long): AppLockSessionState = copy(
        failedAttempts = attempts.failedAttempts,
        lockoutUntilElapsedMs = if (attempts.remainingLockoutMs > 0L) now + attempts.remainingLockoutMs else 0L,
    )

    private fun AppLockSessionState.withRevision(next: AppLockSessionState): AppLockSessionState =
        if (isLocked != next.isLocked || isDecoySession != next.isDecoySession ||
            lockInitialized != next.lockInitialized || requiresPrimaryUnlock != next.requiresPrimaryUnlock
        ) next.copy(sessionRevision = sessionRevision + 1L) else next

    companion object {
        const val MAX_PIN_ATTEMPTS: Int = 5
        const val LOCKOUT_DURATION_MS: Long = 30_000L
    }
}
