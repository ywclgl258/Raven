package com.raven.app.feature.settings

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.security.WebDavConfig
import com.raven.app.core.security.WebDavCredentialStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async

/** Serializes saved switch changes that the application must finish after a settings page closes. */
internal class WebDavAutoSyncWrites(
    private val client: WebDavSyncClient,
    private val applicationScope: CoroutineScope?,
) {
    private val lock = Any()
    private var pending: Deferred<WebDavConfig>? = null

    fun save(
        callerScope: CoroutineScope,
        store: WebDavCredentialStore,
        expected: WebDavConfig,
        enabled: Boolean,
    ): Deferred<WebDavConfig> {
        val write = synchronized(lock) {
            val previous = pending
            (applicationScope ?: callerScope).async(start = CoroutineStart.LAZY) {
                previous?.join()
                client.withSyncLock { saveWebDavAutoSync(store, expected, enabled) }
            }.also { pending = it }
        }
        write.invokeOnCompletion { failure ->
            synchronized(lock) { if (pending === write) pending = null }
            if (failure != null && failure !is CancellationException) {
                RavenLog.w("WebDavSync", "Unable to save the WebDAV automatic upload switch")
            }
        }
        write.start()
        return write
    }

    suspend fun awaitPendingSave() {
        synchronized(lock) { pending }?.join()
    }
}

internal fun saveWebDavAutoSync(store: WebDavCredentialStore, expected: WebDavConfig, enabled: Boolean): WebDavConfig {
    val current = store.load()
    check(current != null && current.copy(autoSyncEnabled = expected.autoSyncEnabled) == expected) {
        "WebDAV 配置已更改，请重新打开页面后重试"
    }
    return if (current.autoSyncEnabled == enabled) current else store.save(current.copy(autoSyncEnabled = enabled))
}
