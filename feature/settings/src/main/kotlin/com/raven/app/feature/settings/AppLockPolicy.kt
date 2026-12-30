package com.raven.app.feature.settings

import com.raven.app.core.common.RustParsers
import com.raven.app.core.database.model.AppSettings

/** Shares only state flags and revision numbers. Credentials remain in the platform vault. */
internal object AppLockPolicy {
    private fun RustParsers.Packet.writeSettings(pin: Boolean, settings: AppSettings) {
        flag(pin)
        flag(settings.appLockEnabled)
        flag(settings.appLockExplicitlyDisabled)
    }

    fun load(current: AppLockSessionState, settings: AppSettings, hasPin: Boolean): AppLockSessionState =
        checkNotNull(RustParsers.request(780, {
            int(1)
            writeSettings(hasPin, settings)
            flag(current.lockInitialized)
            flag(current.isLocked)
            flag(current.isDecoySession)
            flag(current.requiresPrimaryUnlock)
        }) {
            current.copy(
                lockInitialized = true,
                isLocked = flag(),
                isDecoySession = flag(),
                requiresPrimaryUnlock = flag(),
            )
        })

    fun delayMillis(settings: AppSettings, hasPin: Boolean): Long? =
        checkNotNull(RustParsers.request(780, {
            int(4)
            writeSettings(hasPin, settings)
            int(settings.appLockTimeoutSeconds)
        }) { long() }).takeIf { it >= 0L }

    fun acceptsBiometric(state: AppLockSessionState, revision: Long): Boolean =
        RustParsers.request(780, {
            int(3)
            flag(state.lockInitialized)
            flag(state.isLocked)
            flag(state.isVerifying)
            long(revision)
            long(state.sessionRevision)
        }) { flag() } == true
}

/** A missing decision must never remove FLAG_SECURE. */
fun requiresSecureWindow(
    secureSetting: Boolean?,
    privateUnlocked: Boolean,
    lockInitialized: Boolean,
    locked: Boolean,
    trustedSettings: Boolean,
): Boolean = RustParsers.request(780, {
    int(2)
    flag(secureSetting != false)
    flag(privateUnlocked)
    flag(lockInitialized)
    flag(locked)
    flag(trustedSettings)
}) { flag() } != false
