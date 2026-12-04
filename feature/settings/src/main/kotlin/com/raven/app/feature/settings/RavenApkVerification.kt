package com.raven.app.feature.settings

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import java.io.File
import java.security.MessageDigest
import java.util.Locale

class UpdateVerificationException(
    message: String,
    cause: Throwable? = null,
) : SecurityException(message, cause)

/** Verifies a downloaded APK's package, version and signing certificate lineage. */
interface ApkSignatureVerifier {
    fun needsCompatibilityPackage(): Boolean = false

    @Throws(UpdateVerificationException::class)
    fun verify(apkFile: File, releaseTag: String)
}

/** Android package verification before the installer handoff. */
class AndroidApkSignatureVerifier(
    private val context: Context,
    private val appInfo: RavenAppInfo,
) : ApkSignatureVerifier {

    @Suppress("DEPRECATION")
    override fun needsCompatibilityPackage(): Boolean {
        val certHash = appInfo.releaseCertSha256?.takeIf { it.isNotBlank() } ?: return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) return false
        return runCatching {
            val info = context.packageManager.getPackageInfo(
                context.packageName,
                PackageManager.GET_SIGNATURES,
            )
            info.signatures?.any { sha256Hex(it.toByteArray()).equals(certHash, ignoreCase = true) } == true
        }.getOrDefault(false)
    }

    @Suppress("DEPRECATION")
    override fun verify(apkFile: File, releaseTag: String) {
        if (!apkFile.isFile || apkFile.length() <= 0L) {
            throw UpdateVerificationException("安装包文件不存在或为空")
        }
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }
        val candidate = pm.getPackageArchiveInfo(apkFile.absolutePath, flags)
            ?: throw UpdateVerificationException("安装包无法解析或已损坏")
        val installed = runCatching { pm.getPackageInfo(appInfo.packageName, flags) }.getOrNull()
            ?: throw UpdateVerificationException("无法读取当前应用签名信息")

        if (candidate.packageName != appInfo.packageName) {
            throw UpdateVerificationException("安装包包名 (${candidate.packageName}) 与当前应用不符")
        }
        val candidateVersion = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            candidate.longVersionCode
        } else {
            candidate.versionCode.toLong()
        }
        verifyReleaseVersion(candidateVersion, appInfo.versionCode, candidate.versionName, releaseTag)

        val signatureAccepted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val candidateHistory = candidate.signingInfo
                ?.signingCertificateHistory
                ?.map { sha256Hex(it.toByteArray()) }
                ?.toSet()
                .orEmpty()
            val candidateSigners = candidate.signingInfo
                ?.apkContentsSigners
                ?.map { sha256Hex(it.toByteArray()) }
                ?.toSet()
                .orEmpty()
            val validCandidateCerts = candidateHistory + candidateSigners
            val installedSigners = installed.signingInfo
                ?.apkContentsSigners
                ?.map { sha256Hex(it.toByteArray()) }
                ?.toSet()
                .orEmpty()
            isCandidateSignatureAccepted(
                isDebug = appInfo.isDebug,
                expectedReleaseCertSha256 = appInfo.releaseCertSha256,
                candidateCerts = validCandidateCerts,
                installedCerts = installedSigners,
                exactMatchLegacy = false,
            )
        } else {
            val candidateSigs = candidate.signatures?.map { sha256Hex(it.toByteArray()) }?.toSet().orEmpty()
            val installedSigs = installed.signatures?.map { sha256Hex(it.toByteArray()) }?.toSet().orEmpty()
            isCandidateSignatureAccepted(
                isDebug = appInfo.isDebug,
                expectedReleaseCertSha256 = appInfo.releaseCertSha256,
                candidateCerts = candidateSigs,
                installedCerts = installedSigs,
                exactMatchLegacy = true,
            )
        }

        if (!signatureAccepted) {
            throw UpdateVerificationException("安装包签名校验未通过，无法覆盖当前版本，已停止安装")
        }
    }

    internal companion object {
        internal fun verifyReleaseVersion(code: Long, installedCode: Long, name: String?, releaseTag: String) {
            if (code <= installedCode) throw UpdateVerificationException("安装包版本号 $code 必须高于当前版本 $installedCode")
            val expected = releaseTag.trim().removePrefix("v").removePrefix("V")
            if (name.isNullOrBlank() || name != expected) {
                throw UpdateVerificationException("安装包版本名与发布标签 $releaseTag 不一致")
            }
        }

        internal fun isCandidateSignatureAccepted(
            isDebug: Boolean,
            expectedReleaseCertSha256: String?,
            candidateCerts: Set<String>,
            installedCerts: Set<String>,
            exactMatchLegacy: Boolean,
        ): Boolean {
            if (candidateCerts.isEmpty() || installedCerts.isEmpty()) return false
            val matchesInstalled = if (exactMatchLegacy) {
                candidateCerts.map { it.lowercase(Locale.ROOT) }.toSet() ==
                    installedCerts.map { it.lowercase(Locale.ROOT) }.toSet()
            } else {
                installedCerts.all { inst -> candidateCerts.any { it.equals(inst, ignoreCase = true) } }
            }
            if (!matchesInstalled) return false
            if (isDebug) return true

            val pinned = expectedReleaseCertSha256?.trim()?.lowercase(Locale.ROOT)
                ?.takeIf { RavenUpdater.SHA256_REGEX.matches(it) } ?: return false
            return candidateCerts.any { it.equals(pinned, ignoreCase = true) }
        }
    }
}

/** Constructs installer and per-app unknown-sources permission intents. */
object RavenUpdateInstaller {
    fun canRequestPackageInstalls(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            context.packageManager.canRequestPackageInstalls()

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.O)
    fun unknownSourcesPermissionIntent(context: Context): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${context.packageName}".toUri())

    fun createInstallIntent(context: Context, apkFile: File): Intent {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile,
        )
        return Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}

private fun sha256Hex(bytes: ByteArray): String =
    updateDigestHex(MessageDigest.getInstance("SHA-256").digest(bytes))

internal fun updateDigestHex(bytes: ByteArray): String =
    bytes.joinToString("") { b -> String.format(Locale.ROOT, "%02x", b) }
