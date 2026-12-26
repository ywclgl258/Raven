package com.raven.app.feature.settings

import com.raven.app.core.common.ResponseLimitExceeded
import com.raven.app.core.common.ResponseStreams
import com.raven.app.core.common.RustParsers
import com.raven.app.core.network.executeExternalPublicGet
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.DigestOutputStream
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import com.raven.app.core.network.RavenHttpClient
import okhttp3.Request
import okhttp3.ResponseBody

internal class UpdateDownloadUnavailable(message: String, cause: Throwable? = null) : IOException(message, cause)

private fun updateSourceFailure(error: IOException) = UpdateDownloadUnavailable("更新下载连接中断", error)

private inline fun <T> readFromUpdateSource(block: () -> T): T = try {
    block()
} catch (error: IOException) {
    throw updateSourceFailure(error)
}

/** Streams and verifies APKs, and manages the updater's on-disk APK cache. */
internal class UpdateApkFiles(
    private val client: RavenHttpClient,
    private val appVersion: String,
    private val updatesDir: File,
    private val signatureVerifier: ApkSignatureVerifier,
    private val usableSpaceBytes: (File) -> Long,
) {
    suspend fun downloadVerified(
        release: RavenReleaseInfo,
        downloadUrl: String,
        onProgress: (UpdateDownloadProgress) -> Unit,
    ): File {
        val asset = release.asset
        val request = Request.Builder()
            .url(downloadUrl)
            .header("Accept", "application/octet-stream")
            .header("Cache-Control", "no-cache")
            .header("User-Agent", "Raven/$appVersion (Android)")
            .build()

        val targetDir = asset.cacheDirectory(updatesDir)
        check(targetDir.isDirectory || targetDir.mkdirs() || targetDir.isDirectory) {
            "无法创建更新缓存目录"
        }
        if (usableSpaceBytes(targetDir) < asset.sizeBytes) {
            throw IOException("更新缓存空间不足，下载需要 ${asset.sizeBytes} 字节可用空间")
        }
        return executeExternalPublicGet(client, request, mapOpenFailure = ::updateSourceFailure) { response ->
            if (!response.isSuccessful) throw UpdateDownloadUnavailable("更新下载失败：HTTP ${response.code}")
            val body = response.body
            writeVerified(body, targetDir, release, onProgress)
        }
    }

    private suspend fun writeVerified(
        body: ResponseBody,
        targetDir: File,
        release: RavenReleaseInfo,
        onProgress: (UpdateDownloadProgress) -> Unit,
    ): File {
        val asset = release.asset
        val contentLength = body.contentLength()
        if (contentLength >= 0 && contentLength != asset.sizeBytes) {
            throw UpdateVerificationException("安装包响应长度与发布声明不一致，已中止下载")
        }
        val tempFile = File.createTempFile("download-", ".apk", targetDir)
        try {
            val actualHash = digestDownload(body, tempFile, asset.sizeBytes, onProgress)
            val expectedHash = asset.expectedSha256
            if (expectedHash != null && !actualHash.equals(expectedHash, ignoreCase = true)) {
                throw UpdateVerificationException("安装包 SHA-256 摘要校验不一致，已中止安装")
            }
            signatureVerifier.verify(tempFile, release.tagName)
            currentCoroutineContext().ensureActive()

            if (!verifyFile(tempFile, asset.sizeBytes, actualHash, publish = true)) {
                throw UpdateVerificationException("安装包落盘后 SHA-256 摘要校验不一致，已中止安装")
            }
            return File(targetDir, "$actualHash.apk")
        } finally {
            if (tempFile.exists()) tempFile.delete()
        }
    }

    private suspend fun digestDownload(
        body: ResponseBody,
        tempFile: File,
        totalBytes: Long,
        onProgress: (UpdateDownloadProgress) -> Unit,
    ): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val coroutineCtx = currentCoroutineContext()
        val received = body.byteStream().use { input ->
            tempFile.outputStream().use { output ->
                copyApk(input, output, digest, totalBytes, { coroutineCtx.ensureActive() }, onProgress)
            }
        }
        coroutineCtx.ensureActive()
        if (received != totalBytes) {
            throw UpdateDownloadUnavailable("安装包下载不完整（期望 $totalBytes 字节，实际 $received 字节）")
        }
        return updateDigestHex(digest.digest())
    }

    private fun copyApk(
        input: InputStream,
        output: OutputStream,
        digest: MessageDigest,
        totalBytes: Long,
        checkActive: () -> Unit,
        onProgress: (UpdateDownloadProgress) -> Unit,
    ): Long {
        // Only a source failure may retry on a different mirror. Disk errors must propagate unchanged.
        val source = object : FilterInputStream(input) {
            override fun read(bytes: ByteArray): Int = readFromUpdateSource { input.read(bytes) }
        }
        return try {
            ResponseStreams.transfer(source, DigestOutputStream(output, digest), totalBytes, checkActive) {
                onProgress(UpdateDownloadProgress(it, totalBytes))
            }
        } catch (error: ResponseLimitExceeded) {
            throw UpdateVerificationException("安装包大小超出发布声明，已中止下载", error)
        }
    }

    suspend fun findVerified(asset: RavenReleaseAsset, releaseTag: String): File? {
        val dir = asset.cacheDirectory(updatesDir)
        if (!dir.isDirectory) return null
        val candidates = asset.expectedSha256?.let { listOf(File(dir, "$it.apk")) }
            ?: dir.listFiles().orEmpty().toList()
        val coroutineCtx = currentCoroutineContext()
        return candidates.firstOrNull { file ->
            val hashName = file.nameWithoutExtension
            if (!file.isFile || file.extension != "apk" || !RavenUpdater.SHA256_REGEX.matches(hashName)) {
                return@firstOrNull false
            }
            if (file.length() != asset.sizeBytes) return@firstOrNull false
            runCatching {
                coroutineCtx.ensureActive()
                if (!verifyFile(file, asset.sizeBytes, hashName, publish = false)) return@firstOrNull false
                coroutineCtx.ensureActive()
                signatureVerifier.verify(file, releaseTag)
                true
            }.onFailure { if (it is CancellationException) throw it }.getOrDefault(false)
        }
    }

    suspend fun prune(keepFile: File?) {
        val apkRoot = File(updatesDir, "apk")
        if (!apkRoot.isDirectory) return
        val keepCanonical = keepFile?.let { runCatching { it.canonicalFile }.getOrNull() }
        for (dir in apkRoot.listFiles().orEmpty()) {
            if (!dir.isDirectory) continue
            pruneDirectory(dir, keepCanonical)
        }
    }

    private suspend fun pruneDirectory(dir: File, keepCanonical: File?) {
        for (file in dir.listFiles().orEmpty()) {
            if (!file.isFile) continue
            val sameAsKeep = keepCanonical != null &&
                runCatching { file.canonicalFile == keepCanonical }.getOrDefault(false)
            if (!sameAsKeep) deleteWithRetry(file)
        }
        if (dir.list().isNullOrEmpty()) dir.delete()
    }

    private suspend fun deleteWithRetry(file: File) {
        repeat(3) { attempt ->
            if (!file.exists() || file.delete()) return@repeat
            if (attempt < 2) delay(20L)
        }
    }
}

private fun verifyFile(file: File, size: Long, hash: String, publish: Boolean): Boolean =
    when (RustParsers.request(652, {
        text(file.absolutePath)
        long(size)
        text(hash)
        flag(publish)
    }) { int() }) {
        1 -> true
        0 -> false
        else -> throw IOException("无法校验或保存更新缓存")
    }
