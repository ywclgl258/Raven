package com.raven.app.feature.settings

import android.os.Build
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.DefaultAppDispatchers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.media.storage.availableStorageBytes
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import com.raven.app.core.network.RavenHttpClient

internal const val UPDATE_LOG_TAG = "RavenUpdater"

/** Coordinates release checks, verified APK downloads and pending update state. */
class RavenUpdater(
    private val appInfo: RavenAppInfo,
    metadataClient: RavenHttpClient,
    downloadClient: RavenHttpClient,
    updatesDir: File,
    private val signatureVerifier: ApkSignatureVerifier,
    private val stateStore: UpdateStateStore = FileUpdateStateStore(File(updatesDir, "updater-state.json")),
    private val supportedAbisProvider: () -> List<String> = {
        runCatching { Build.SUPPORTED_ABIS?.toList().orEmpty() }.getOrDefault(emptyList())
    },
    private val dispatchers: AppDispatchers = DefaultAppDispatchers(),
    private val clockMs: () -> Long = System::currentTimeMillis,
    releasesApiBaseUrlOverride: String? = null,
    usableSpaceBytes: (File) -> Long = ::availableStorageBytes,
) {
    private val operationMutex = Mutex()
    internal val currentVersion: String get() = appInfo.versionName
    private val discovery = UpdateReleaseDiscovery(
        metadataClient,
        appInfo,
        (releasesApiBaseUrlOverride ?: appInfo.releasesApiBaseUrl).trimEnd('/'),
    )
    private val apkFiles = UpdateApkFiles(downloadClient, appInfo.versionName, updatesDir, signatureVerifier, usableSpaceBytes)

    suspend fun shouldRunAutoCheck(autoUpdateEnabled: Boolean): Boolean {
        if (!autoUpdateEnabled || appInfo.isDebug) return false
        return !isAutoCheckThrottled()
    }

    suspend fun checkForUpdate(manual: Boolean): UpdateCheckOutcome {
        if (appInfo.isDebug) {
            return UpdateCheckOutcome.DebugBuildSkipped(
                message = "当前为开发版 (${appInfo.versionName})，仅正式版支持在线检查更新",
            )
        }
        if (!manual && isAutoCheckThrottled()) return UpdateCheckOutcome.Throttled
        if (!operationMutex.tryLock()) {
            return UpdateCheckOutcome.Error("正在处理更新检查，请稍候")
        }
        return try {
            withContext(dispatchers.io) { checkLatestRelease() }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            RavenLog.w(UPDATE_LOG_TAG, "update check failed", e)
            UpdateCheckOutcome.Error(
                message = e.message ?: "更新检查失败，请检查网络连接",
                cause = e,
            )
        } finally {
            operationMutex.unlock()
        }
    }

    private suspend fun isAutoCheckThrottled(): Boolean {
        val state = stateStore.read()
        val elapsed = clockMs() - state.lastCheckedAtMs
        return state.lastCheckedAtMs > 0L && elapsed < AUTO_CHECK_INTERVAL_MS
    }

    private suspend fun checkLatestRelease(): UpdateCheckOutcome {
        val latest = when (val result = discovery.latest()) {
            is UpdateReleaseDiscovery.Result.Latest -> result
            is UpdateReleaseDiscovery.Result.Unavailable -> return UpdateCheckOutcome.Error(result.message)
        }
        val previous = stateStore.read()
        stateStore.write(previous.copy(lastCheckedAtMs = clockMs()))

        val release = latest.release
        val remoteTag = release.tagName.trim()
        val version = parseSemVer(remoteTag)
        if (version == null || version.prerelease != null || release.draft || release.prerelease) {
            return UpdateCheckOutcome.Error("未获取到有效的正式版本发布信息")
        }
        if (!isRemoteVersionNewer(remoteTag, appInfo.versionName)) {
            apkFiles.prune(keepFile = null)
            return UpdateCheckOutcome.UpToDate(currentVersion = appInfo.versionName, latestTag = remoteTag)
        }
        val selectedDto = selectReleaseAsset(
            assets = release.assets,
            compatibilityMode = signatureVerifier.needsCompatibilityPackage(),
            supportedAbis = supportedAbisProvider(),
        ) ?: return UpdateCheckOutcome.Error("此版本暂未提供适配当前设备的正式 APK，请稍后重试")

        val asset = RavenReleaseAsset.fromDto(release.id, selectedDto)
        val cached = apkFiles.findVerified(asset, remoteTag)
        return UpdateCheckOutcome.UpdateAvailable(
            RavenReleaseInfo(
                releaseId = release.id,
                tagName = remoteTag,
                title = release.name.ifBlank { remoteTag },
                releaseNotes = release.body.orEmpty().trim().take(MAX_RELEASE_NOTES_CHARS),
                htmlUrl = release.htmlUrl,
                asset = asset,
                cachedApk = cached,
                sourceBaseUrl = latest.baseUrl,
                history = ReleaseHistoryBuilder(currentVersion, remoteTag).apply { add(release) }.build(),
            ),
        )
    }

    internal suspend fun releaseHistory(release: RavenReleaseInfo, previous: ReleaseHistory): ReleaseHistory =
        withContext(dispatchers.io) { discovery.history(release, previous) }

    /** Streams the selected asset and publishes it only after size, digest and APK verification. */
    suspend fun downloadAndVerify(
        release: RavenReleaseInfo,
        onProgress: (UpdateDownloadProgress) -> Unit = {},
    ): File {
        if (!operationMutex.tryLock()) {
            throw IllegalStateException("另一个更新任务正在执行，请稍候")
        }
        return try {
            withContext(dispatchers.io) { downloadOrReuse(release, onProgress) }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            RavenLog.e(UPDATE_LOG_TAG, "update download/verify failed ${release.tagName}", e)
            throw e
        } finally {
            operationMutex.unlock()
        }
    }

    private suspend fun downloadOrReuse(release: RavenReleaseInfo, onProgress: (UpdateDownloadProgress) -> Unit): File {
        val asset = release.asset
        if (asset.sizeBytes > MAX_APK_BYTES) {
            throw UpdateVerificationException("安装包超过下载大小上限")
        }
        apkFiles.findVerified(asset, release.tagName)?.let { cached ->
            onProgress(UpdateDownloadProgress(asset.sizeBytes, asset.sizeBytes))
            return cached
        }

        val (verifiedFile, downloadedAsset) = try {
            apkFiles.downloadVerified(release, discovery.downloadUrl(release), onProgress) to asset
        } catch (error: UpdateDownloadUnavailable) {
            currentCoroutineContext().ensureActive()
            val mirror = discovery.matchingMirror(release) ?: throw error
            RavenLog.w(UPDATE_LOG_TAG, "GitHub APK unavailable; downloading matching VPS asset", error)
            apkFiles.downloadVerified(mirror, discovery.downloadUrl(mirror), onProgress) to mirror.asset
        }
        val currentState = stateStore.read()
        stateStore.write(
            currentState.copy(
                pendingTag = release.tagName,
                pendingReleaseId = downloadedAsset.releaseId,
                pendingAssetId = downloadedAsset.assetId,
                pendingSizeBytes = downloadedAsset.sizeBytes,
                pendingSha256 = verifiedFile.nameWithoutExtension,
            ),
        )
        apkFiles.prune(keepFile = verifiedFile)
        RavenLog.i(UPDATE_LOG_TAG, "update asset verified ${release.tagName} ${asset.assetId}")
        return verifiedFile
    }

    companion object {
        const val AUTO_CHECK_INTERVAL_MS: Long = 12L * 60L * 60L * 1_000L
        internal const val MAX_METADATA_BYTES = 1024L * 1024L
        internal const val MAX_APK_BYTES = 512L * 1024L * 1024L
        internal const val MAX_RELEASE_NOTES_CHARS: Int = 8_000
        internal val SHA256_REGEX = Regex("^[0-9a-f]{64}$")

        /** Compares numeric segments and prereleases, accepting a leading v or V. */
        fun isRemoteVersionNewer(remoteTag: String, currentVersion: String): Boolean =
            isNewerReleaseTag(remoteTag, currentVersion)

        /** Prefers the configured compatibility variant and device ABI, excluding debug APKs. */
        fun selectReleaseAsset(
            assets: List<GitHubReleaseAssetDto>,
            compatibilityMode: Boolean = false,
            supportedAbis: List<String> = emptyList(),
        ): GitHubReleaseAssetDto? = chooseReleaseAsset(assets, compatibilityMode, supportedAbis)
    }
}
