package com.raven.app.shared.bridge.port

/** Metadata describing one verified release artifact for a target platform. */
data class AppUpdateRelease(
    val versionName: String,
    val versionCode: Int,
    val platform: String,
    val assetUrl: String,
    val assetFileName: String,
    val sizeBytes: Long,
    val sha256: String,
    val releaseNotes: String = "",
)

/** Outcome of checking an update channel manifest. */
sealed interface AppUpdateCheckResult {
    data class UpdateAvailable(val release: AppUpdateRelease) : AppUpdateCheckResult
    data object UpToDate : AppUpdateCheckResult
    data class Failed(val reason: String) : AppUpdateCheckResult
}

/** Outcome of verifying a downloaded installer/archive against its manifest. */
sealed interface AppUpdateVerifyResult {
    data class Verified(val filePath: String, val sha256: String) : AppUpdateVerifyResult
    data class Rejected(val reason: String) : AppUpdateVerifyResult
}

/**
 * Cross-platform self-update port:
 * - Android: `RavenUpdater` + `AndroidApkSignatureVerifier` (v1/v2/v3 cert pin)
 * - Windows: SHA-256 + size verified `.msi` / `.zip` installer launcher
 */
interface AppUpdaterPort {
    suspend fun checkForUpdate(
        manifestUrl: String,
        currentVersionName: String,
        currentVersionCode: Int,
    ): AppUpdateCheckResult

    fun verifyDownloadedArtifact(
        filePath: String,
        expectedSha256: String,
        expectedSizeBytes: Long,
    ): AppUpdateVerifyResult

    fun launchInstaller(verifiedFilePath: String): Boolean
}
