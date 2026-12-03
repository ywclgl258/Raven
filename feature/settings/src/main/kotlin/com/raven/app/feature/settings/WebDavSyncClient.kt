package com.raven.app.feature.settings

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.network.awaitResponse
import com.raven.app.core.database.model.BackupSummary as DatabaseBackupSummary
import com.raven.app.core.database.model.WebDavAutoSyncState
import com.raven.app.core.database.repository.BackupDataRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.model.RavenBackupPayload
import com.raven.app.core.model.Shelf
import com.raven.app.core.security.BackupCodec
import com.raven.app.core.security.BackupSummary as SecurityBackupSummary
import com.raven.app.core.security.BackupValidator
import com.raven.app.core.security.DecodedBackup
import com.raven.app.core.security.WebDavConfig
import com.raven.app.core.security.WebDavCredentialStore
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.encodeToStream
import okhttp3.CookieJar
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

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
        val decoded: DecodedBackup,
        val summary: SecurityBackupSummary,
        val remoteFileName: String,
        val endpointLabel: String,
        val downloadedAtMs: Long,
        val revision: WebDavAutoSyncState,
    ) : WebDavSyncOutcome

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
 * - Uses its own pre-built [OkHttpClient] derived once from the shared API client: `NO_COOKIES`
 *   (site session cookies never leak to a third-party DAV host) and no automatic redirects.
 * - Never exposes credentials/passphrases in logs or error messages.
 */
class WebDavSyncClient(
    apiClient: OkHttpClient,
    private val backupDataRepository: BackupDataRepository,
    private val backupCodec: BackupCodec,
    private val backupValidator: BackupValidator,
    private val preferencesRepository: PreferencesRepository,
    private val appInfo: RavenAppInfo,
    private val dispatchers: AppDispatchers,
    private val clockMs: () -> Long = System::currentTimeMillis,
    autoSyncScope: CoroutineScope? = null,
) {
    /**
     * Built exactly once (never per request) from Koin's shared API client. Cookies are disabled
     * because this client talks to a user-supplied third-party host that must not receive any
     * site session; redirects are handled manually by [executeFollowingSafeRedirects].
     */
    private val syncClient: OkHttpClient = apiClient.newBuilder()
        .cookieJar(CookieJar.NO_COOKIES)
        .cache(null)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .readTimeout(60, java.util.concurrent.TimeUnit.SECONDS)
        .callTimeout(0, java.util.concurrent.TimeUnit.SECONDS)
        .build()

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
            val fingerprint = localFingerprint(payload)
            if (remote.exists && matchesLocalFingerprint(config, state, fingerprint)) {
                if (state.failureCount != 0 || fingerprint != state.localFingerprint) {
                    preferencesRepository.setWebDavAutoSyncState(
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
            preferencesRepository.setWebDavAutoSyncState(
                state.copy(hasConflict = true, failureCount = 0, retryAfter = 0L),
            )
        } catch (_: Exception) {
            val failures = state.failureCount.coerceIn(0, MAX_BACKOFF_EXPONENT) + 1
            val delayMs = FIRST_RETRY_MS shl (failures - 1)
            preferencesRepository.setWebDavAutoSyncState(
                state.copy(failureCount = failures, retryAfter = clockMs() + delayMs),
            )
            RavenLog.w(TAG, "Automatic WebDAV sync failed")
        }
    }

    suspend fun testConnection(rawConfig: WebDavConfig): WebDavSyncOutcome = withContext(dispatchers.io) {
        try {
            val config = assertNormalized(rawConfig)
            val origin = originOf(config)
            val request = Request.Builder()
                .url(directoryUrl(config))
                .method("PROPFIND", "".toRequestBody("application/xml".toMediaType()))
                .header("Depth", "0")
                .header("Authorization", Credentials.basic(config.username, config.password, Charsets.UTF_8))
                .header("User-Agent", userAgent())
                .build()

            executeFollowingSafeRedirects(request, origin).use { response ->
                when {
                    response.code in 200..299 ->
                        WebDavSyncOutcome.Connected("WebDAV 服务连接正常 (HTTP ${response.code})")
                    response.code == 401 || response.code == 403 ->
                        WebDavSyncOutcome.Error("WebDAV 账号或密码认证失败 (HTTP ${response.code})")
                    response.code == 405 -> {
                        // Some lightweight servers reject PROPFIND with 405; verify file endpoint with HEAD
                        probeRemoteFileWithHead(config, origin)
                    }
                    else ->
                        WebDavSyncOutcome.Error("WebDAV 服务返回 HTTP ${response.code}")
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            WebDavSyncOutcome.Error(e.message ?: "无法连接 WebDAV 服务器", cause = e)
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
                uploadBackup(config, payload, localFingerprint(payload), remote)
            } catch (failure: RemoteChangedException) {
                preferencesRepository.setWebDavAutoSyncState(state.copy(hasConflict = true))
                throw failure
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            WebDavSyncOutcome.Error(e.message ?: "上传云端加密备份失败", cause = e)
        }
    }

    private suspend fun uploadBackup(
        config: WebDavConfig,
        payload: RavenBackupPayload,
        fingerprint: String,
        remote: RemoteRevision,
    ): WebDavSyncOutcome.PushCompleted {
        val summary = backupValidator.validate(payload)
        val passphraseChars = config.backupPassphrase.toCharArray()
        val encoded = try {
            backupCodec.encode(payload, passphraseChars)
        } finally {
            passphraseChars.fill('\u0000')
        }
        try {
            val origin = originOf(config)
            // Explicit overwrite may replace an existing file on a DAV server without a strong
            // validator. Creation and every known revision still use an atomic precondition.
            val conditional = !remote.exists || remote.etag != null
            val request = fileRequest(config, remote.url)
                .put(encoded.toRequestBody(OCTET_STREAM))
                .apply {
                    remote.etag?.let { header("If-Match", it) }
                    if (!remote.exists) header("If-None-Match", "*")
                }
                .build()

            val uploaded = executeFollowingSafeRedirects(request, origin).use { response ->
                when {
                    conditional && response.code in CONFLICT_STATUS_CODES -> throw RemoteChangedException()
                    response.code == 401 || response.code == 403 ->
                        throw IOException("WebDAV 认证失败或无写入权限 (HTTP ${response.code})")
                    !response.isSuccessful -> throw IOException("WebDAV 上传失败：HTTP ${response.code}")
                }
                RemoteRevision(response.request.url, exists = true, etag = response.strongEtag())
            }
            val etag = uploaded.etag ?: verifyUploadedRevision(config, uploaded.url, encoded)
            val timestamp = persistSyncTimestamp(
                WebDavAutoSyncState(
                    targetKey = syncTargetKey(config),
                    remoteResourceKey = resourceKey(uploaded.url),
                    remoteEtag = etag,
                    localFingerprint = fingerprint,
                    hasConflict = conditional && etag == null,
                ),
            )
            return WebDavSyncOutcome.PushCompleted(
                uploadedBytes = encoded.size,
                summary = summary,
                syncedAtMs = timestamp.epochMs,
                syncTimestampSaved = timestamp.saved,
                timestampWarning = timestamp.warning,
            )
        } finally {
            encoded.fill(0)
        }
    }

    /**
     * Downloads, decrypts and validates the cloud snapshot **without touching Room**, so the UI
     * can show the same full preview + explicit confirm flow that local file restore offers.
     */
    suspend fun pullPreview(rawConfig: WebDavConfig): WebDavSyncOutcome = withContext(dispatchers.io) {
        val config = try {
            assertNormalized(rawConfig)
        } catch (e: Exception) {
            return@withContext WebDavSyncOutcome.Error(e.message ?: "WebDAV 配置无效", cause = e)
        }

        val passphraseChars = config.backupPassphrase.toCharArray()
        var rawBytes: ByteArray? = null
        try {
            val origin = originOf(config)
            val request = fileRequest(config).get().build()

            val revision = executeFollowingSafeRedirects(request, origin).use { response ->
                if (response.code == 404) {
                    return@withContext WebDavSyncOutcome.Error("远端尚无备份文件 (${config.remoteFileName})")
                }
                if (response.code == 401 || response.code == 403) {
                    return@withContext WebDavSyncOutcome.Error("WebDAV 认证失败或无读取权限 (HTTP ${response.code})")
                }
                if (!response.isSuccessful) {
                    return@withContext WebDavSyncOutcome.Error("下载云端备份失败：HTTP ${response.code}")
                }
                val body = response.body ?: throw IOException("WebDAV 返回空响应")
                rawBytes = readBoundedBytes(body.byteStream(), BackupRestoreViewModel.MAX_BACKUP_WIRE_BYTES)
                WebDavAutoSyncState(
                    targetKey = syncTargetKey(config),
                    remoteResourceKey = resourceKey(response.request.url),
                    remoteEtag = response.strongEtag(),
                )
            }
            val downloaded = requireNotNull(rawBytes)

            val decoded = backupCodec.decode(downloaded, passphraseChars)
            val validatedSummary = backupValidator.validate(decoded.payload)
            val downloadedAt = clockMs()
            WebDavSyncOutcome.PullPreviewReady(
                downloadedBytes = downloaded.size,
                decoded = decoded,
                summary = validatedSummary,
                remoteFileName = config.remoteFileName,
                endpointLabel = originLabel(config),
                downloadedAtMs = downloadedAt,
                revision = revision,
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            WebDavSyncOutcome.Error(e.message ?: "下载并解密云端备份失败", cause = e)
        } finally {
            passphraseChars.fill('\u0000')
            rawBytes?.fill(0)
        }
    }

    /**
     * Persists a [WebDavSyncOutcome.PullPreviewReady] snapshot that the user explicitly confirmed.
     * The merge itself is atomic in [BackupDataRepository]; the timestamp write is reported separately.
     */
    suspend fun applyConfirmedPull(preview: WebDavSyncOutcome.PullPreviewReady): WebDavSyncOutcome =
        withSyncLock {
            try {
                val revision = preview.revision.copy(localFingerprint = localFingerprint(preview.decoded.payload))
                val merged = backupDataRepository.applyBackup(
                    incoming = preview.decoded.payload,
                    appVersion = appInfo.versionName,
                )
                val timestamp = persistSyncTimestamp(revision)
                WebDavSyncOutcome.PullCompleted(
                    mergedSummary = merged,
                    syncedAtMs = timestamp.epochMs,
                    syncTimestampSaved = timestamp.saved,
                    timestampWarning = timestamp.warning,
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                WebDavSyncOutcome.Error(e.message ?: "合并云端备份失败，已完整回滚本地数据", cause = e)
            }
        }

    private data class RemoteRevision(val url: HttpUrl, val exists: Boolean, val etag: String?)

    private suspend fun acknowledgedRemote(config: WebDavConfig, state: WebDavAutoSyncState): RemoteRevision {
        val remote = readRemoteRevision(config)
        if (remote.exists) {
            val etag = remote.etag ?: throw RemoteChangedException()
            if (etag != state.remoteEtag || resourceKey(remote.url) != state.remoteResourceKey) {
                throw RemoteChangedException()
            }
        }
        return remote
    }

    private suspend fun readRemoteRevision(config: WebDavConfig): RemoteRevision {
        val origin = originOf(config)
        val head = fileRequest(config).head().build()
        val headRevision = executeFollowingSafeRedirects(head, origin).use { response ->
            if (response.code == 405 || response.code == 501) null else response.toRemoteRevision()
        }
        return headRevision?.takeIf { !it.exists || it.etag != null }
            ?: executeFollowingSafeRedirects(fileRequest(config).get().build(), origin).use { it.toRemoteRevision() }
    }

    private fun Response.toRemoteRevision(): RemoteRevision = when {
        code == 404 -> RemoteRevision(request.url, exists = false, etag = null)
        isSuccessful -> RemoteRevision(request.url, exists = true, etag = strongEtag())
        else -> throw IOException("无法检查远端备份 (HTTP $code)")
    }

    /** Some DAV servers return a strong validator on GET only. Verify the just-uploaded bytes. */
    private suspend fun verifyUploadedRevision(config: WebDavConfig, url: HttpUrl, encoded: ByteArray): String? {
        return try {
            executeFollowingSafeRedirects(fileRequest(config, url).get().build(), originOf(config)).use { response ->
                if (!response.isSuccessful || response.request.url != url) return null
                val etag = response.strongEtag() ?: return null
                val body = response.body ?: return null
                val downloaded = readBoundedBytes(body.byteStream(), encoded.size)
                try {
                    etag.takeIf { downloaded.contentEquals(encoded) }
                } finally {
                    downloaded.fill(0)
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            null
        }
    }

    private fun Response.strongEtag(): String? = header("ETag")?.takeIf { STRONG_ETAG.matches(it) }

    private fun fileRequest(config: WebDavConfig, url: HttpUrl = remoteFileUrl(config)): Request.Builder =
        Request.Builder()
            .url(url)
            .header("Authorization", Credentials.basic(config.username, config.password, Charsets.UTF_8))
            .header("Cache-Control", "no-cache")
            .header("User-Agent", userAgent())

    private fun syncTargetKey(config: WebDavConfig): String =
        sha256("${remoteFileUrl(config)}\n${config.username}")

    internal fun matchesTarget(draft: WebDavConfig, targetKey: String): Boolean =
        targetKey.isNotEmpty() && runCatching { syncTargetKey(assertNormalized(draft)) == targetKey }.getOrDefault(false)

    private fun resourceKey(url: HttpUrl): String = sha256(url.toString())

    private fun sha256(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8)).toHexString()

    private suspend fun matchesLocalFingerprint(
        config: WebDavConfig,
        state: WebDavAutoSyncState,
        fingerprint: String,
    ): Boolean {
        val previous = state.localFingerprint ?: return false
        if (previous.startsWith(FINGERPRINT_PREFIX)) return previous == fingerprint

        // Older clients included tag schedules. Compare the content of the acknowledged file
        // once so the digest upgrade cannot cause a redundant remote write.
        val preview = pullPreview(config)
        if (preview is WebDavSyncOutcome.Error) throw IOException(preview.message, preview.cause)
        check(preview is WebDavSyncOutcome.PullPreviewReady)
        if (preview.revision.remoteEtag != state.remoteEtag || preview.revision.remoteResourceKey != state.remoteResourceKey) {
            throw RemoteChangedException()
        }
        return localFingerprint(preview.decoded.payload) == fingerprint
    }

    @OptIn(ExperimentalSerializationApi::class)
    private fun localFingerprint(payload: RavenBackupPayload): String {
        // Check timestamps change during quiet background refreshes. Exclude those and export
        // timestamps from change detection while preserving them in the uploaded snapshot.
        val comparable = payload.copy(
            exportedAt = 0L,
            appVersion = "",
            shelves = payload.shelves.map { shelf ->
                if (shelf.id == Shelf.WATCH_LATER_ID && shelf.createdAt == payload.exportedAt &&
                    shelf.modifiedAt == payload.exportedAt
                ) shelf.copy(createdAt = 0L, modifiedAt = 0L) else shelf
            },
            tagSubscriptions = payload.tagSubscriptions.map {
                it.copy(lastCheckedAt = null, avgUpdateIntervalMs = null, nextCheckAfterMs = null)
            },
            seriesFollows = payload.seriesFollows.map { it.copy(lastCheckedAt = null) },
            savedSearches = payload.savedSearches.map { it.copy(lastCheckedAt = null) },
        )
        val digest = MessageDigest.getInstance("SHA-256")
        val sink = object : OutputStream() {
            override fun write(value: Int) = Unit
            override fun write(bytes: ByteArray, offset: Int, length: Int) = Unit
        }
        Json.encodeToStream(RavenBackupPayload.serializer(), comparable, DigestOutputStream(sink, digest))
        return FINGERPRINT_PREFIX + digest.digest().toHexString()
    }

    private class RemoteChangedException : IOException("远端备份版本需要确认，请先拉取并预览合并，或确认覆盖。")

    private suspend fun probeRemoteFileWithHead(config: WebDavConfig, origin: WebDavOrigin): WebDavSyncOutcome {
        val request = Request.Builder()
            .url(remoteFileUrl(config))
            .head()
            .header("Authorization", Credentials.basic(config.username, config.password, Charsets.UTF_8))
            .header("User-Agent", userAgent())
            .build()
        return executeFollowingSafeRedirects(request, origin).use { headResp ->
            when (headResp.code) {
                in 200..299 -> WebDavSyncOutcome.Connected("WebDAV 服务连接正常，远端已有备份")
                404 -> WebDavSyncOutcome.Connected("WebDAV 服务认证正常（远端尚未创建备份）")
                401, 403 -> WebDavSyncOutcome.Error("WebDAV 账号或密码认证失败 (HTTP ${headResp.code})")
                else -> WebDavSyncOutcome.Error("WebDAV 服务返回 HTTP ${headResp.code}")
            }
        }
    }

    // ---- URL component handling ------------------------------------------------------------

    /**
     * Resolves the remote backup resource by appending [WebDavConfig.remoteFileName] as a URL
     * **path segment**. A query string or `#fragment` present on the configured directory can
     * therefore never swallow or rename the file (e.g. `…/dav?token=x` -> `…/dav/raven-sync.rvnbk?token=x`).
     */
    internal fun remoteFileUrl(config: WebDavConfig): HttpUrl {
        val base = config.endpointUrl.toHttpUrlOrNull()
            ?: throw IOException("WebDAV 服务器地址无效")
        val basePath = base.encodedPath.ifEmpty { "/" }.let { if (it.endsWith('/')) it else "$it/" }
        return base.newBuilder()
            .encodedPath(basePath)
            .addPathSegment(config.remoteFileName)
            .fragment(null)
            .build()
    }

    /**
     * The configured collection itself: same path with a trailing slash, query preserved,
     * fragment dropped so a literal `#` in the setting cannot truncate the request target.
     */
    private fun directoryUrl(config: WebDavConfig): HttpUrl {
        val base = config.endpointUrl.toHttpUrlOrNull()
            ?: throw IOException("WebDAV 服务器地址无效")
        val basePath = base.encodedPath.ifEmpty { "/" }.let { if (it.endsWith('/')) it else "$it/" }
        return base.newBuilder()
            .encodedPath(basePath)
            .fragment(null)
            .build()
    }

    private fun originOf(config: WebDavConfig): WebDavOrigin {
        val url = config.endpointUrl.toHttpUrlOrNull()
            ?: throw IOException("WebDAV 服务器地址无效")
        if (!url.isHttps) throw IOException("WebDAV 服务器地址必须使用 HTTPS")
        return WebDavOrigin(
            host = url.host.lowercase(Locale.ROOT),
            effectivePort = url.effectivePort(),
        )
    }

    private fun originLabel(config: WebDavConfig): String {
        val url = config.endpointUrl.toHttpUrlOrNull()
            ?: return config.endpointUrl
        return buildString {
            append(url.host)
            val port = url.effectivePort()
            if (port != 443) append(':').append(port)
            append(url.encodedPath.ifEmpty { "/" })
        }
    }

    /**
     * Exact-origin comparison: scheme must be `https`, host must match byte-for-byte
     * (case-insensitive), and the **effective** port must match (implicit 443 included).
     */
    private fun HttpUrl.isSameOriginAs(origin: WebDavOrigin): Boolean =
        isHttps && host.equals(origin.host, ignoreCase = true) && effectivePort() == origin.effectivePort

    /**
     * Effective port. OkHttp may report `-1` for an unspecified port, so the scheme default is
     * filled in explicitly; `https://host` and `https://host:443` must compare as equal.
     */
    private fun HttpUrl.effectivePort(): Int = when {
        port > 0 -> port
        scheme.equals("https", ignoreCase = true) -> 443
        scheme.equals("http", ignoreCase = true) -> 80
        else -> -1
    }

    // ---- Redirect-safe execution ------------------------------------------------------------

    /**
     * Executes [request], following up to [MAX_REDIRECTS] redirects **manually** so that each hop
     * is origin-checked before anything is sent. Because automatic redirects are disabled on
     * [syncClient], OkHttp itself can never replay a PUT body or Authorization header to a
     * foreign host or an `http://` downgrade.
     *
     * 307 / 308 preserve the method and body and are followed after the origin check. 301 / 302 /
     * 303 cannot silently degrade a `PUT` into a body-less `GET` — that would make a rejected
     * upload look successful (and drop the ciphertext), so they abort the operation instead.
     */
    private suspend fun executeFollowingSafeRedirects(
        request: Request,
        origin: WebDavOrigin,
    ): Response {
        var current = request
        var hops = 0
        while (true) {
            val response = syncClient.newCall(current).awaitResponse()
            val code = response.code
            if (code !in REDIRECT_STATUS_CODES) {
                if (!response.request.url.isSameOriginAs(origin)) {
                    response.close()
                    throw WebDavOriginViolationException()
                }
                return response
            }

            val location = response.header("Location")
            response.close()
            if (current.header("If-Match") != null || current.header("If-None-Match") != null) {
                throw RemoteChangedException()
            }
            if (location.isNullOrBlank()) throw IOException("WebDAV 返回了缺少 Location 的重定向 (HTTP $code)")
            if (hops >= MAX_REDIRECTS) throw IOException("WebDAV 重定向次数过多，已中止操作")

            val nextUrl = current.url.resolve(location)
                ?: throw WebDavOriginViolationException()
            if (!nextUrl.isSameOriginAs(origin)) throw WebDavOriginViolationException()

            if (code != 307 && code != 308) {
                // Only a body-less request may be re-issued as GET; a PUT must fail loudly.
                if (current.method != "GET" && current.method != "HEAD") {
                    throw IOException(
                        "WebDAV 以 HTTP $code 重定向写入请求，无法在保留备份内容的前提下继续，已中止上传",
                    )
                }
                current = current.newBuilder().url(nextUrl).get().build()
            } else {
                current = current.newBuilder().url(nextUrl).build()
            }
            hops++
        }
    }

    private data class WebDavOrigin(
        val host: String,
        val effectivePort: Int,
    )

    private class WebDavOriginViolationException :
        IOException("WebDAV 重定向跳转到非目标域名、非目标端口或降级为非 HTTPS，已拒绝转发请求与备份内容")

    // ---- Timestamp truthfulness -------------------------------------------------------------

    private class TimestampWrite(
        val epochMs: Long,
        val saved: Boolean,
        val warning: String?,
    )

    /**
     * Records "last sync" separately from the remote operation. A local DataStore failure after a
     * successful upload/download must surface as a warning, not as a failed sync.
     */
    private suspend fun persistSyncTimestamp(revision: WebDavAutoSyncState): TimestampWrite {
        val now = clockMs()
        return try {
            preferencesRepository.setWebDavSyncCompleted(now, revision)
            TimestampWrite(now, saved = true, warning = null)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            TimestampWrite(
                epochMs = now,
                saved = false,
                warning = "云端操作已成功，但本机“最近同步时间”写入失败（${e.message ?: "未知错误"}），下次打开页面可能显示旧时间。",
            )
        }
    }

    // ---- HTTP plumbing ----------------------------------------------------------------------

    private fun userAgent(): String = "Raven/${appInfo.versionName} (Android)"

    /** Normalizes the raw config and rejects values the client cannot safely address. */
    private fun assertNormalized(rawConfig: WebDavConfig): WebDavConfig {
        val normalized = WebDavCredentialStore.validateAndNormalize(rawConfig)
        if (normalized.endpointUrl.toHttpUrlOrNull() == null) {
            throw IOException("WebDAV 服务器地址无法解析")
        }
        return normalized
    }

    private suspend fun readBoundedBytes(
        input: java.io.InputStream,
        maxBytes: Int,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        val coroutineCtx = currentCoroutineContext()
        input.use { stream ->
            while (true) {
                coroutineCtx.ensureActive()
                val read = stream.read(buffer)
                if (read < 0) break
                if (out.size() + read > maxBytes) {
                    throw IOException("远端备份超过安全体积上限，已停止下载")
                }
                out.write(buffer, 0, read)
            }
        }
        return out.toByteArray()
    }


    companion object {
        private const val TAG = "WebDavSyncClient"
        private const val FINGERPRINT_PREFIX = "v2:"
        private const val FIRST_RETRY_MS = 24L * 60L * 60L * 1_000L
        private const val MAX_BACKOFF_EXPONENT = 2
        private val CONFLICT_STATUS_CODES = setOf(409, 412)
        private val STRONG_ETAG = Regex("\"[!#-~]*\"")
        private val OCTET_STREAM = "application/octet-stream".toMediaType()
        private const val MAX_REDIRECTS = 5
        private val REDIRECT_STATUS_CODES = setOf(301, 302, 303, 307, 308)
    }
}
