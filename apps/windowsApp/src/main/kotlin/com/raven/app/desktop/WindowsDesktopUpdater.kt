package com.raven.app.desktop

import com.raven.app.shared.bridge.port.AppUpdateCheckResult
import com.raven.app.shared.bridge.port.AppUpdateRelease
import com.raven.app.shared.bridge.port.AppUpdateVerifyResult
import com.raven.app.shared.bridge.port.AppUpdaterPort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.MessageDigest
import java.util.Locale

private const val WINDOWS_PLATFORM = "windows-x64"
private const val MAX_UPDATE_BYTES: Long = 512L * 1024L * 1024L
private val SEMVER_REGEX = Regex("""^\d+\.\d+\.\d+$""")
private val SHA256_REGEX = Regex("""^[0-9a-fA-F]{64}$""")
private val ALLOWED_EXTENSIONS = setOf("msi", "zip")

/** Strict 3-part decimal semver comparison (`candidate > current`). */
fun isSemverNewer(candidate: String, current: String): Boolean {
    if (!SEMVER_REGEX.matches(candidate) || !SEMVER_REGEX.matches(current)) return false
    val cParts = candidate.split('.').map(String::toInt)
    val curParts = current.split('.').map(String::toInt)
    for (i in 0..2) {
        if (cParts[i] != curParts[i]) return cParts[i] > curParts[i]
    }
    return false
}

/**
 * Parses and strictly validates a Windows update channel `latest.json` payload.
 * Rejects non-HTTPS URLs, wrong platforms, oversized payloads, invalid SHA-256, or non `.msi`/`.zip` files.
 */
fun parseWindowsUpdateManifest(json: String): AppUpdateRelease {
    val platform = extractJsonString(json, "platform")
        ?: throw IllegalArgumentException("Missing platform field")
    require(platform == WINDOWS_PLATFORM) { "Unsupported platform: $platform" }

    val versionName = extractJsonString(json, "versionName")
        ?: throw IllegalArgumentException("Missing versionName field")
    require(SEMVER_REGEX.matches(versionName)) { "Invalid versionName: $versionName" }

    val versionCode = extractJsonLong(json, "versionCode")?.toInt()
        ?: throw IllegalArgumentException("Missing versionCode field")
    require(versionCode > 0) { "versionCode must be positive" }

    val assetUrl = extractJsonString(json, "assetUrl")
        ?: throw IllegalArgumentException("Missing assetUrl field")
    require(assetUrl.startsWith("https://", ignoreCase = true)) { "assetUrl must use HTTPS" }

    val assetFileName = extractJsonString(json, "assetFileName")
        ?: throw IllegalArgumentException("Missing assetFileName field")
    val ext = assetFileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
    require(ext in ALLOWED_EXTENSIONS) { "Unsupported Windows update extension: $ext" }

    val sizeBytes = extractJsonLong(json, "sizeBytes")
        ?: throw IllegalArgumentException("Missing sizeBytes field")
    require(sizeBytes in 1L..MAX_UPDATE_BYTES) { "sizeBytes out of allowed range: $sizeBytes" }

    val sha256 = extractJsonString(json, "sha256")
        ?: throw IllegalArgumentException("Missing sha256 field")
    require(SHA256_REGEX.matches(sha256)) { "Invalid SHA-256 digest" }

    val notes = extractJsonString(json, "releaseNotes").orEmpty()
    return AppUpdateRelease(
        versionName = versionName,
        versionCode = versionCode,
        platform = platform,
        assetUrl = assetUrl,
        assetFileName = assetFileName,
        sizeBytes = sizeBytes,
        sha256 = sha256.lowercase(Locale.ROOT),
        releaseNotes = notes,
    )
}

private fun extractJsonString(json: String, key: String): String? {
    val pattern = Regex(""""${Regex.escape(key)}"\s*:\s*"((?:\\.|[^"\\])*)"""")
    val raw = pattern.find(json)?.groupValues?.getOrNull(1) ?: return null
    return raw.replace("\\\"", "\"").replace("\\n", "\n").replace("\\\\", "\\")
}

private fun extractJsonLong(json: String, key: String): Long? {
    val pattern = Regex(""""${Regex.escape(key)}"\s*:\s*(-?\d+)""")
    return pattern.find(json)?.groupValues?.getOrNull(1)?.toLongOrNull()
}

/**
 * Windows Desktop [AppUpdaterPort] fetching HTTPS `windows/latest.json`, verifying exact byte size
 * and constant-time SHA-256 before launching `msiexec.exe` or revealing the portable `.zip`.
 */
class WindowsDesktopUpdater(
    private val manifestFetcher: suspend (String) -> String = ::fetchHttpsText,
) : AppUpdaterPort {
    override suspend fun checkForUpdate(
        manifestUrl: String,
        currentVersionName: String,
        currentVersionCode: Int,
    ): AppUpdateCheckResult {
        if (!manifestUrl.startsWith("https://", ignoreCase = true)) {
            return AppUpdateCheckResult.Failed("Update manifest URL must use HTTPS")
        }
        return try {
            val payload = manifestFetcher(manifestUrl)
            val release = parseWindowsUpdateManifest(payload)
            val newer = release.versionCode > currentVersionCode ||
                (release.versionCode == currentVersionCode && isSemverNewer(release.versionName, currentVersionName))
            if (newer) {
                AppUpdateCheckResult.UpdateAvailable(release)
            } else {
                AppUpdateCheckResult.UpToDate
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppUpdateCheckResult.Failed(e.message ?: "Failed to check Windows updates")
        }
    }

    override fun verifyDownloadedArtifact(
        filePath: String,
        expectedSha256: String,
        expectedSizeBytes: Long,
    ): AppUpdateVerifyResult {
        val file = File(filePath)
        if (!file.isFile) return AppUpdateVerifyResult.Rejected("Artifact not found: $filePath")
        if (!SHA256_REGEX.matches(expectedSha256)) {
            return AppUpdateVerifyResult.Rejected("Expected SHA-256 digest is malformed")
        }
        if (file.length() != expectedSizeBytes) {
            return AppUpdateVerifyResult.Rejected(
                "Size mismatch: actual=${file.length()} expected=$expectedSizeBytes",
            )
        }
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buf)
                if (read < 0) break
                digest.update(buf, 0, read)
            }
        }
        val actualBytes = digest.digest()
        val expectedBytes = hexToBytes(expectedSha256)
        if (!MessageDigest.isEqual(actualBytes, expectedBytes)) {
            return AppUpdateVerifyResult.Rejected("SHA-256 digest mismatch")
        }
        return AppUpdateVerifyResult.Verified(file.absolutePath, bytesToHex(actualBytes))
    }

    override fun launchInstaller(verifiedFilePath: String): Boolean {
        val file = File(verifiedFilePath)
        if (!file.isFile) return false
        val ext = file.extension.lowercase(Locale.ROOT)
        return runCatching {
            when (ext) {
                "msi" -> ProcessBuilder("msiexec.exe", "/i", file.absolutePath).start()
                "zip" -> ProcessBuilder("explorer.exe", "/select,${file.absolutePath}").start()
                else -> return false
            }
            true
        }.getOrDefault(false)
    }

    private fun hexToBytes(hex: String): ByteArray {
        val out = ByteArray(hex.length / 2)
        for (i in out.indices) {
            out[i] = hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        return out
    }

    private fun bytesToHex(bytes: ByteArray): String =
        bytes.joinToString("") { "%02x".format(it) }

    companion object {
        private suspend fun fetchHttpsText(url: String): String = withContext(Dispatchers.IO) {
            val client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build()
            val req = HttpRequest.newBuilder(URI.create(url)).GET().build()
            val resp = client.send(req, HttpResponse.BodyHandlers.ofString())
            if (resp.statusCode() !in 200..299) {
                error("HTTP ${resp.statusCode()} while fetching update manifest")
            }
            resp.body()
        }
    }
}
