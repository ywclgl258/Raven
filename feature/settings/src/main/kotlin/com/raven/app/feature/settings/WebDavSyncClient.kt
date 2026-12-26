package com.raven.app.feature.settings

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.model.BackupSummary as DatabaseBackupSummary
import com.raven.app.core.database.model.WebDavAutoSyncState
import com.raven.app.core.database.repository.BackupDataRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.security.BackupCodec
import com.raven.app.core.security.BackupSummary as SecurityBackupSummary
import com.raven.app.core.security.BackupValidator
import com.raven.app.core.security.PreparedBackup
import com.raven.app.core.security.WebDavConfig
import com.raven.app.core.security.WebDavCredentialStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.CookieJar
import com.raven.app.core.network.RavenHttpClient

sealed interface WebDavSyncOutcome {
    data class Connected(val message: String) : WebDavSyncOutcome

    data class PushCompleted(
        val uploadedBytes: Int,
        val summary: SecurityBackupSummary,
        val syncedAtMs: Long,
        /** False when the remote upload succeeded but the local "last sync" write failed. */
        val syncTimestampSaved: Boolean,
        val timestampWarning: String?,
    ) : WebDavSyncOutcome

    /**
     * Downloaded + decrypted + validated cloud snapshot. Nothing has been written to Room yet;
     * the caller must render this preview and wait for an explicit confirm, mirroring the
     * local-file import contract.
     */
    data class PullPreviewReady(
        val downloadedBytes: Int,
        val decoded: PreparedBackup,
        val summary: SecurityBackupSummary,
        val remoteFileName: String,
        val endpointLabel: String,
        val downloadedAtMs: Long,
        val revision: WebDavAutoSyncState,
    ) : WebDavSyncOutcome, java.io.Closeable {
        override fun close() = decoded.close()
    }

    data class PullCompleted(
        val mergedSummary: DatabaseBackupSummary,
        val syncedAtMs: Long,
        /** False when the merge succeeded but the local "last sync" write failed. */
        val syncTimestampSaved: Boolean,
        val timestampWarning: String?,
    ) : WebDavSyncOutcome

    data class Error(
        val message: String,
        val cause: Throwable? = null,
    ) : WebDavSyncOutcome
}

/**
 * End-to-end encrypted WebDAV sync client (`PROPFIND` / `PUT` / `GET`) backed by
 * [BackupCodec] and [BackupDataRepository].
 *
 * Security invariants:
 * - Strictly requires HTTPS endpoints validated via [WebDavCredentialStore.validateAndNormalize].
 * - References are resolved by URL **path segments** ([remoteFileUrl]); a query string or fragment
 *   in the configured directory can never absorb the file name.
 * - Redirects are followed manually, one hop at a time. Every hop is checked for the exact
 *   `https` scheme + host + effective port of the configured endpoint **before** the request
 *   (including the PUT body) is sent, so credentials or backup ciphertext are never forwarded
 *   to a foreign origin or a downgraded scheme.
 * - Uses its own pre-built [RavenHttpClient] derived once from the shared API client: `NO_COOKIES`
 *   (site session cookies never leak to a third-party DAV host) and no automatic redirects.
 * - Never exposes credentials/passphrases in logs or error messages.
 */
class WebDavSyncClient(
    apiClient: RavenHttpClient,
    internal val backupDataRepository: BackupDataRepository,
    internal val backupCodec: BackupCodec,
    internal val backupValidator: BackupValidator,
    internal val preferencesRepository: PreferencesRepository,
    internal val appInfo: RavenAppInfo,
    internal val dispatchers: AppDispatchers,
    internal val clockMs: () -> Long = System::currentTimeMillis,
    autoSyncScope: CoroutineScope? = null,
) {
    /**
     * Built exactly once (never per request) from Koin's shared API client. Cookies are disabled
     * because this client talks to a user-supplied third-party host that must not receive any
     * site session; redirects are handled manually by [executeFollowingSafeRedirects].
     */
    internal val syncClient: RavenHttpClient = apiClient.copy(
        cookieJar = CookieJar.NO_COOKIES,
        cache = null,
        followRedirects = false,
        followSslRedirects = false,
        retryOnConnectionFailure = false,
        readTimeoutMillis = 60_000,
        callTimeoutMillis = 0,
    )

    private val syncMutex = Mutex()
    internal val autoSyncWrites = WebDavAutoSyncWrites(this, autoSyncScope)

    internal suspend fun <T> withSyncLock(operation: suspend () -> T): T =
        withContext(dispatchers.io) { syncMutex.withLock { operation() } }

    /** Uploads only a locally changed snapshot and only against an acknowledged remote revision. */
    suspend fun runAutoSync(store: WebDavCredentialStore) {
        autoSyncWrites.awaitPendingSave()
        withSyncLock { runAutoSyncLocked(store) }
    }

    private suspend fun runAutoSyncLocked(store: WebDavCredentialStore) {
        val settings = preferencesRepository.currentSettings()
        val now = clockMs()
        var state = settings.webDavAutoSync
        if (now < state.retryAfter) return
        try {
            val config = store.load()?.takeIf { it.autoSyncEnabled }?.let(::assertNormalized)
                ?.takeIf { it.backupPassphrase.length >= BackupCodec.MIN_PASSWORD_LENGTH }
                ?: return
            val targetKey = syncTargetKey(config)
            if (state.targetKey != targetKey) state = WebDavAutoSyncState(targetKey = targetKey)
            if (state.hasConflict) return

            val payload = backupDataRepository.exportPayloadForAutomaticSync(appInfo.versionName) ?: return
            val remote = acknowledgedRemote(config, state)
            val fingerprint = webDavContentFingerprint(payload)
            if (remote.exists && matchesLocalFingerprint(config, state, fingerprint)) {
                if (state.failureCount != 0 || fingerprint != state.localFingerprint) {
                    preferencesRepository.sync.setWebDavAutoSyncState(
                        state.copy(localFingerprint = fingerprint, failureCount = 0, retryAfter = 0L),
                    )
                }
                return
            }
            val outcome = uploadBackup(config, payload, fingerprint, remote)
            if (!outcome.syncTimestampSaved) RavenLog.w(TAG, "Unable to save automatic WebDAV revision")
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: RemoteChangedException) {
            preferencesRepository.sync.setWebDavAutoSyncState(
                state.copy(hasConflict = true, failureCount = 0, retryAfter = 0L),
            )
        } catch (_: Exception) {
            val failures = state.failureCount.coerceIn(0, MAX_BACKOFF_EXPONENT) + 1
            val delayMs = FIRST_RETRY_MS shl (failures - 1)
            preferencesRepository.sync.setWebDavAutoSyncState(
                state.copy(failureCount = failures, retryAfter = clockMs() + delayMs),
            )
            RavenLog.w(TAG, "Automatic WebDAV sync failed")
        }
    }

    suspend fun pushBackup(rawConfig: WebDavConfig): WebDavSyncOutcome =
        withSyncLock { pushBackupLocked(rawConfig, forceOverwrite = false) }

    suspend fun forceOverwritePush(rawConfig: WebDavConfig): WebDavSyncOutcome =
        withSyncLock { pushBackupLocked(rawConfig, forceOverwrite = true) }

    internal suspend fun pushBackupLocked(
        rawConfig: WebDavConfig,
        forceOverwrite: Boolean = false,
        requireCurrentConflict: Boolean = false,
    ): WebDavSyncOutcome {
        return try {
            val config = assertNormalized(rawConfig)
            require(config.backupPassphrase.length >= BackupCodec.MIN_PASSWORD_LENGTH) {
                "上传需要至少 ${BackupCodec.MIN_PASSWORD_LENGTH} 个字符的加密口令。可先用旧口令恢复已有备份。"
            }
            val targetKey = syncTargetKey(config)
            val state = preferencesRepository.currentSettings().webDavAutoSync
                .takeIf { it.targetKey == targetKey } ?: WebDavAutoSyncState(targetKey = targetKey)
            if (requireCurrentConflict && !state.hasConflict) {
                return WebDavSyncOutcome.Error("当前 WebDAV 目标没有待确认的版本冲突，请先尝试普通上传。")
            }
            try {
                val remote = if (forceOverwrite) readRemoteRevision(config) else acknowledgedRemote(config, state)
                val payload = backupDataRepository.exportPayload(appVersion = appInfo.versionName)
                uploadBackup(config, payload, webDavContentFingerprint(payload), remote)
            } catch (failure: RemoteChangedException) {
                preferencesRepository.sync.setWebDavAutoSyncState(state.copy(hasConflict = true))
                throw failure
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            WebDavSyncOutcome.Error(e.message ?: "上传云端加密备份失败", cause = e)
        }
    }

    companion object {
        private const val TAG = "WebDavSyncClient"
        private const val FIRST_RETRY_MS = 24L * 60L * 60L * 1_000L
        private const val MAX_BACKOFF_EXPONENT = 2
    }
}
