package com.raven.app.feature.settings

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build
import java.io.File
import java.util.Locale
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Runtime application identity for settings consumers outside the app module. */
data class RavenAppInfo(
    val versionName: String,
    val versionCode: Long,
    val isDebug: Boolean,
    val packageName: String,
    val githubOwner: String = DEFAULT_GITHUB_OWNER,
    val githubRepo: String = DEFAULT_GITHUB_REPO,
    val mirrorReleasesApiBaseUrl: String? = DEFAULT_MIRROR_RELEASES_API_BASE_URL,
    val releaseCertSha256: String? = null,
) {
    val releasesApiBaseUrl: String
        get() = "https://api.github.com/repos/$githubOwner/$githubRepo/releases"

    companion object {
        const val DEFAULT_GITHUB_OWNER: String = "ywclgl258"
        const val DEFAULT_GITHUB_REPO: String = "Raven"
        const val DEFAULT_MIRROR_RELEASES_API_BASE_URL: String =
            "https://ywclgl258.us.ci:8443/raven/releases"
        const val DEFAULT_PACKAGE_NAME: String = "com.raven.app"

        @Suppress("DEPRECATION")
        fun fromContext(
            context: Context,
            githubOwner: String = DEFAULT_GITHUB_OWNER,
            githubRepo: String = DEFAULT_GITHUB_REPO,
            releaseCertSha256: String? = null,
        ): RavenAppInfo {
            val appCtx = context.applicationContext
            val pkg = appCtx.packageName.orEmpty().ifBlank { DEFAULT_PACKAGE_NAME }
            val debuggable = runCatching {
                (appCtx.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
            }.getOrDefault(false)
            val pkgInfo = runCatching {
                appCtx.packageManager.getPackageInfo(pkg, 0)
            }.getOrNull()
            val versionName = pkgInfo?.versionName?.takeIf { it.isNotBlank() } ?: "0.1.0"
            val versionCode = when {
                pkgInfo == null -> 1L
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.P -> pkgInfo.longVersionCode
                else -> pkgInfo.versionCode.toLong()
            }
            return RavenAppInfo(
                versionName = versionName,
                versionCode = versionCode,
                isDebug = debuggable,
                packageName = pkg,
                githubOwner = githubOwner,
                githubRepo = githubRepo,
                releaseCertSha256 = releaseCertSha256,
            )
        }
    }
}

@Serializable
internal data class GitHubReleaseDto(
    val id: Long = 0L,
    @SerialName("tag_name") val tagName: String = "",
    val name: String = "",
    val body: String? = null,
    @SerialName("html_url") val htmlUrl: String = "",
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    val assets: List<GitHubReleaseAssetDto> = emptyList(),
    val history: List<ReleaseNotesDto> = emptyList(),
)

@Serializable
internal data class ReleaseNotesDto(
    @SerialName("tag_name") val tagName: String = "",
    val name: String? = null,
    val body: String? = null,
    val draft: Boolean = false,
    val prerelease: Boolean = false,
)

@Serializable
data class GitHubReleaseAssetDto(
    val id: Long = 0L,
    val name: String = "",
    val size: Long = 0L,
    @SerialName("browser_download_url") val browserDownloadUrl: String = "",
    val digest: String? = null,
)

data class RavenReleaseAsset(
    val releaseId: Long,
    val assetId: Long,
    val fileName: String,
    val sizeBytes: Long,
    val downloadUrl: String,
    val expectedSha256: String?,
) {
    init {
        require(releaseId > 0L && assetId > 0L && sizeBytes > 0L) { "更新资产元数据无效" }
        require(expectedSha256 == null || RavenUpdater.SHA256_REGEX.matches(expectedSha256)) { "更新资产 SHA-256 摘要格式无效" }
    }

    fun cacheDirectory(updatesRoot: File): File = File(updatesRoot, "apk/$releaseId-$assetId")

    companion object {
        fun fromDto(releaseId: Long, dto: GitHubReleaseAssetDto): RavenReleaseAsset {
            val rawDigest = dto.digest?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
            val sha256 = when {
                rawDigest == null -> null
                rawDigest.startsWith("sha256:") -> rawDigest.removePrefix("sha256:")
                else -> throw IllegalArgumentException("不受支持的资产摘要算法：$rawDigest")
            }
            return RavenReleaseAsset(
                releaseId = releaseId,
                assetId = dto.id,
                fileName = dto.name,
                sizeBytes = dto.size,
                downloadUrl = dto.browserDownloadUrl,
                expectedSha256 = sha256,
            )
        }
    }
}

data class RavenReleaseInfo(
    val releaseId: Long,
    val tagName: String,
    val title: String,
    val releaseNotes: String,
    val htmlUrl: String,
    val asset: RavenReleaseAsset,
    val cachedApk: File? = null,
    /** The endpoint that supplied this metadata; downloads must stay on the same working source. */
    val sourceBaseUrl: String? = null,
    val history: ReleaseHistory = ReleaseHistory(emptyList(), complete = false),
)

sealed interface UpdateCheckOutcome {
    data class UpdateAvailable(val release: RavenReleaseInfo) : UpdateCheckOutcome
    data class UpToDate(val currentVersion: String, val latestTag: String) : UpdateCheckOutcome
    data class DebugBuildSkipped(val message: String) : UpdateCheckOutcome
    data object Throttled : UpdateCheckOutcome
    data class Error(val message: String, val cause: Throwable? = null) : UpdateCheckOutcome
}

data class UpdateDownloadProgress(
    val downloadedBytes: Long,
    val totalBytes: Long,
) {
    val fraction: Float
        get() = if (totalBytes <= 0L) 0f else (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
}
