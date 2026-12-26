package com.raven.app.feature.settings

import com.raven.app.core.database.model.WebDavAutoSyncState
import com.raven.app.core.security.PreparedBackup
import com.raven.app.core.security.WebDavConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext

/**
 * Downloads, decrypts and validates the cloud snapshot **without touching Room**, so the UI
 * can show the same full preview + explicit confirm flow that local file restore offers.
 */
internal suspend fun WebDavSyncClient.pullPreview(rawConfig: WebDavConfig): WebDavSyncOutcome {
    var pending: PreparedBackup? = null
    try {
        val outcome = withContext(dispatchers.io) { downloadPreview(rawConfig) { pending = it } }
        if (outcome is WebDavSyncOutcome.PullPreviewReady) pending = null
        return outcome
    } finally {
        pending?.close()
    }
}

private suspend fun WebDavSyncClient.downloadPreview(
    rawConfig: WebDavConfig,
    onPrepared: (PreparedBackup) -> Unit,
): WebDavSyncOutcome {
    val config = try {
        assertNormalized(rawConfig)
    } catch (e: Exception) {
        return WebDavSyncOutcome.Error(e.message ?: "WebDAV 配置无效", cause = e)
    }

    val passphraseChars = config.backupPassphrase.toCharArray()
    var rawBytes: ByteArray? = null
    return try {
        val origin = originOf(config)
        val request = fileRequest(config).get().build()

        val revision = executeFollowingSafeRedirects(request, origin).use { response ->
            if (response.code == 404) {
                return WebDavSyncOutcome.Error("远端尚无备份文件 (${config.remoteFileName})")
            }
            if (response.code == 401 || response.code == 403) {
                return WebDavSyncOutcome.Error("WebDAV 认证失败或无读取权限 (HTTP ${response.code})")
            }
            if (!response.isSuccessful) {
                return WebDavSyncOutcome.Error("下载云端备份失败：HTTP ${response.code}")
            }
            val body = response.body
            rawBytes = readBoundedBytes(body.byteStream(), BackupRestoreViewModel.MAX_BACKUP_WIRE_BYTES)
            WebDavAutoSyncState(
                targetKey = syncTargetKey(config),
                remoteResourceKey = webDavResourceKey(response.request.url),
                remoteEtag = response.strongEtag(),
            )
        }
        val downloaded = requireNotNull(rawBytes)

        var digest: WebDavPreviewFingerprint? = null
        val decoded = backupCodec.prepareImport(
            downloaded, passphraseChars, backupDataRepository.supportsNativeRestore,
            onMetadata = { digest = WebDavPreviewFingerprint(it) },
            onPage = { name, page -> checkNotNull(digest).append(name, page) },
        )
        onPrepared(decoded)
        val fingerprint = digest?.finish() ?: webDavContentFingerprint(decoded.payload)
        val downloadedAt = clockMs()
        WebDavSyncOutcome.PullPreviewReady(
            downloadedBytes = downloaded.size,
            decoded = decoded,
            summary = decoded.summary,
            remoteFileName = config.remoteFileName,
            endpointLabel = originLabel(config),
            downloadedAtMs = downloadedAt,
            revision = revision.copy(localFingerprint = fingerprint),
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
 * The merge itself is atomic in [com.raven.app.core.database.repository.BackupDataRepository];
 * the timestamp write is reported separately.
 */
internal suspend fun WebDavSyncClient.applyConfirmedPull(preview: WebDavSyncOutcome.PullPreviewReady): WebDavSyncOutcome =
    withSyncLock {
        try {
            val merged = backupDataRepository.applyPrepared(preview.decoded, appInfo.versionName)
            val timestamp = persistSyncTimestamp(preview.revision)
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
