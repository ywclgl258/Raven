package com.raven.app

import com.raven.app.feature.reader.ReaderWindowSession

/**
 * Host-level ownership controller for [MainActivity]'s reader window controls
 * (immersive system bars, screen brightness, `FLAG_KEEP_SCREEN_ON`, and volume-key paging).
 *
 * Ensures that during overlapping Compose Navigation transitions from Reader A to Reader B,
 * A's late `onDispose` (`session.release()`) or stale effect callbacks can never overwrite
 * B's active window configuration or hardware key listener.
 */
internal class ReaderWindowHostController(
    private val applySystemBarsVisible: (Boolean) -> Unit,
    private val applyReaderBrightness: (Float) -> Unit,
    private val applyKeepScreenOn: (Boolean) -> Unit,
    private val applyVolumeKeyHandler: (((up: Boolean, isLongPress: Boolean) -> Boolean)?) -> Unit,
) {
    private val lock = Any()
    private var activeOwnerToken: String? = null

    fun currentOwnerToken(): String? = synchronized(lock) { activeOwnerToken }

    fun acquireSession(sessionToken: String): ReaderWindowSession {
        synchronized(lock) {
            activeOwnerToken = sessionToken
        }
        return OwnedReaderWindowSession(sessionToken)
    }

    private fun isOwner(token: String): Boolean = synchronized(lock) { activeOwnerToken == token }

    private fun releaseOwner(token: String): Boolean = synchronized(lock) {
        if (activeOwnerToken == token) {
            activeOwnerToken = null
            true
        } else {
            false
        }
    }

    private inner class OwnedReaderWindowSession(
        override val sessionToken: String,
    ) : ReaderWindowSession {

        override fun setSystemBarsVisible(visible: Boolean) {
            if (isOwner(sessionToken)) {
                applySystemBarsVisible(visible)
            }
        }

        override fun setReaderBrightness(value: Float) {
            if (isOwner(sessionToken)) {
                applyReaderBrightness(value)
            }
        }

        override fun setKeepScreenOn(enabled: Boolean) {
            if (isOwner(sessionToken)) {
                applyKeepScreenOn(enabled)
            }
        }

        override fun registerVolumeKeyHandler(
            handler: ((up: Boolean, isLongPress: Boolean) -> Boolean)?,
        ) {
            if (isOwner(sessionToken)) {
                applyVolumeKeyHandler(handler)
            }
        }

        override fun release() {
            if (releaseOwner(sessionToken)) {
                applyVolumeKeyHandler(null)
                applySystemBarsVisible(true)
                applyReaderBrightness(-1f)
                applyKeepScreenOn(false)
            }
        }
    }
}
