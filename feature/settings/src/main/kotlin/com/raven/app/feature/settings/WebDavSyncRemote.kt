package com.raven.app.feature.settings

import com.raven.app.core.database.model.WebDavAutoSyncState
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.RavenBackupPayload
import com.raven.app.core.security.WebDavConfig
import java.io.IOException
import kotlinx.coroutines.CancellationException
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

private val OCTET_STREAM = "application/octet-stream".toMediaType()
private val CONFLICT_STATUS_CODES = setOf(409, 412)

internal suspend fun WebDavSyncClient.uploadBackup(
    config: WebDavConfig,
    payload: RavenBackupPayload,
    fingerprint: String,
    remote: WebDavRemoteRevision,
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
        val request = fileRequest(config, remote.url)
            .put(encoded.toRequestBody(OCTET_STREAM))
            .let(remote::applyWritePrecondition)
            .build()

        val uploaded = executeFollowingSafeRedirects(request, origin).use { response ->
            when {
                remote.hasWritePrecondition && response.code in CONFLICT_STATUS_CODES -> throw RemoteChangedException()
                response.code == 401 || response.code == 403 ->
                    throw IOException("WebDAV 认证失败或无写入权限 (HTTP ${response.code})")
                !response.isSuccessful -> throw IOException("WebDAV 上传失败：HTTP ${response.code}")
            }
            response.toRemoteRevision()
        }
        val etag = uploaded.etag ?: verifyUploadedRevision(config, uploaded.url, encoded)
        val timestamp = persistSyncTimestamp(
            WebDavAutoSyncState(
                targetKey = syncTargetKey(config),
                remoteResourceKey = webDavResourceKey(uploaded.url),
                remoteEtag = etag,
                localFingerprint = fingerprint,
                hasConflict = remote.hasWritePrecondition && etag == null,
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

internal suspend fun WebDavSyncClient.acknowledgedRemote(config: WebDavConfig, state: WebDavAutoSyncState): WebDavRemoteRevision =
    readRemoteRevision(config).also { it.requireAcknowledgedBy(state) }

internal suspend fun WebDavSyncClient.readRemoteRevision(config: WebDavConfig): WebDavRemoteRevision {
    val origin = originOf(config)
    val head = fileRequest(config).head().build()
    val headRevision = executeFollowingSafeRedirects(head, origin).use { response ->
        if (response.code == 405 || response.code == 501) null else response.toRemoteRevision()
    }
    return headRevision?.takeIf { !it.exists || it.etag != null }
        ?: executeFollowingSafeRedirects(fileRequest(config).get().build(), origin).use { it.toRemoteRevision() }
}

/** Some DAV servers return a strong validator on GET only. Verify the just-uploaded bytes. */
internal suspend fun WebDavSyncClient.verifyUploadedRevision(config: WebDavConfig, url: HttpUrl, encoded: ByteArray): String? {
    return try {
        executeFollowingSafeRedirects(fileRequest(config, url).get().build(), originOf(config)).use { response ->
            if (!response.isSuccessful || response.request.url != url) return null
            val etag = response.strongEtag() ?: return null
            val body = response.body
            val downloaded = readBoundedBytes(body.byteStream(), encoded.size)
            try {
                etag.takeIf { downloaded.contentEquals(encoded) }
            } finally {
                downloaded.fill(0)
            }
        }
    } catch (ce: CancellationException) {
        throw ce
    } catch (error: Exception) {
        RavenLog.w("WebDavSync", "remote fetch failed (${error.javaClass.simpleName})")
        null
    }
}

internal suspend fun WebDavSyncClient.matchesLocalFingerprint(
    config: WebDavConfig,
    state: WebDavAutoSyncState,
    fingerprint: String,
): Boolean {
    val previous = state.localFingerprint ?: return false
    if (previous.hasCurrentWebDavFingerprintFormat()) return previous == fingerprint

    // Older clients included tag schedules. Compare the content of the acknowledged file
    // once so the digest upgrade cannot cause a redundant remote write.
    val preview = pullPreview(config)
    if (preview is WebDavSyncOutcome.Error) throw IOException(preview.message, preview.cause)
    check(preview is WebDavSyncOutcome.PullPreviewReady)
    if (!state.acknowledgesRemoteVersion(preview.revision.remoteResourceKey, preview.revision.remoteEtag)) {
        throw RemoteChangedException()
    }
    return webDavContentFingerprint(preview.decoded.payload) == fingerprint
}

internal class TimestampWrite(
    val epochMs: Long,
    val saved: Boolean,
    val warning: String?,
)

/**
 * Records "last sync" separately from the remote operation. A local DataStore failure after a
 * successful upload/download must surface as a warning, not as a failed sync.
 */
internal suspend fun WebDavSyncClient.persistSyncTimestamp(revision: WebDavAutoSyncState): TimestampWrite {
    val now = clockMs()
    return try {
        preferencesRepository.sync.setWebDavSyncCompleted(now, revision)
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
