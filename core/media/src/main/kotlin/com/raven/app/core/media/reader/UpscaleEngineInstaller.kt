package com.raven.app.core.media.reader

import android.content.Context
import android.os.Build
import com.raven.app.core.common.NativeDrainableResponseBody
import com.raven.app.core.common.ResponseStreams
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.media.storage.AtomicFiles
import com.raven.app.core.media.storage.toDigestHex
import com.raven.app.core.network.executeExternalPublicGet
import java.io.File
import java.io.IOException
import java.security.DigestOutputStream
import java.security.MessageDigest
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import com.raven.app.core.network.RavenHttpClient
import okhttp3.Request

sealed interface UpscaleEngineState {
    data object NotInstalled : UpscaleEngineState
    data class Downloading(val downloadedBytes: Long, val totalBytes: Long) : UpscaleEngineState
    data object Ready : UpscaleEngineState
    data class Failed(val message: String) : UpscaleEngineState
}

/** True when [file] already holds the exact engine artifact size from [entry]. */
internal fun upscaleEngineFileMatches(file: File, entry: UpscaleEngineEntry): Boolean =
    file.isFile && file.length() == entry.sizeBytes

/**
 * On-demand downloader for the native AI upscale engine (`libncnn.so`, ~10.5 MB).
 *
 * The engine used to ship inside every APK. It is now fetched from the Raven model channel the
 * first time local AI upscaling is installed, SHA-256 verified and unpacked into filesDir, so
 * users who never upscale never pay the download or the package size.
 */
class UpscaleEngineInstaller internal constructor(
    private val engineRoot: File,
    private val cacheDir: File,
    private val supportedAbis: List<String>,
    private val catalog: UpscaleModelCatalog?,
    private val httpClient: RavenHttpClient,
) {
    constructor(context: Context, httpClient: RavenHttpClient) : this(
        engineRoot = File(context.applicationContext.filesDir, "raven_sr/engine"),
        cacheDir = context.applicationContext.cacheDir,
        supportedAbis = Build.SUPPORTED_ABIS.toList(),
        catalog = UpscaleModelCatalogLoader.load(context.applicationContext),
        httpClient = httpClient,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<UpscaleEngineState>(UpscaleEngineState.NotInstalled)
    private var downloadJob: Job? = null

    /** Engine artifact for this device ABI, or null when the ABI is not published yet. */
    val entry: UpscaleEngineEntry? = catalog?.let { selectUpscaleEngine(it.engines, supportedAbis) }
    val state: StateFlow<UpscaleEngineState> = _state.asStateFlow()

    init {
        refresh()
    }

    @Synchronized
    fun refresh() {
        if (downloadJob?.isActive == true) return
        _state.value = if (installedPath() != null) UpscaleEngineState.Ready else UpscaleEngineState.NotInstalled
    }

    /** Lightweight installation check for the UI. Native loading must use verifiedPathForLoad. */
    fun installedPath(): String? {
        val artifact = entry ?: return null
        val target = installedFile(artifact)
        return if (upscaleEngineFileMatches(target, artifact)) target.absolutePath else null
    }

    internal fun verifiedPathForLoad(): String? {
        val artifact = entry ?: return null
        val target = installedFile(artifact)
        if (!upscaleEngineFileMatches(target, artifact)) return null
        val digest = MessageDigest.getInstance("SHA-256")
        try {
            target.forEachBlock(64 * 1024) { bytes, size -> digest.update(bytes, 0, size) }
            if (digest.digest().toDigestHex().equals(artifact.sha256, ignoreCase = true)) return target.absolutePath
        } catch (error: IOException) {
            RavenLog.w(TAG, "Unable to read AI upscale engine", error)
        }
        if (!target.delete()) RavenLog.w(TAG, "Could not remove invalid upscale engine")
        _state.value = UpscaleEngineState.Failed("引擎校验失败，请重新下载")
        return null
    }

    @Synchronized
    fun download() {
        val artifact = entry ?: return
        if (downloadJob?.isActive == true) return
        if (_state.value !is UpscaleEngineState.Failed && installedPath() != null) {
            refresh()
            return
        }
        downloadJob = scope.launch {
            val result = try {
                install(artifact)
                UpscaleEngineState.Ready
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                RavenLog.w(TAG, "Unable to install AI upscale engine", error)
                UpscaleEngineState.Failed(error.message ?: "引擎下载失败")
            }
            publish(result, currentCoroutineContext())
        }
    }

    @Synchronized
    fun delete() {
        downloadJob?.cancel()
        downloadJob = null
        entry?.let { installedFile(it).delete() }
        _state.value = UpscaleEngineState.NotInstalled
    }

    @Synchronized
    private fun publish(state: UpscaleEngineState, context: CoroutineContext) {
        context.ensureActive()
        // A StateFlow collector can retry inline before this coroutine returns.
        if (state is UpscaleEngineState.Ready || state is UpscaleEngineState.Failed) downloadJob = null
        _state.value = state
    }

    private suspend fun install(artifact: UpscaleEngineEntry) {
        val total = artifact.sizeBytes.coerceAtLeast(1L)
        val context = currentCoroutineContext()
        publish(UpscaleEngineState.Downloading(0L, total), context)
        cacheDir.mkdirs()
        val temp = File.createTempFile("raven-engine-", ".part", cacheDir)
        try {
            check(artifact.urls.isNotEmpty()) { "No engine download URL configured" }
            var lastError: Exception? = null
            for (url in artifact.urls) {
                context.ensureActive()
                try {
                    downloadAndVerify(url, artifact, temp)
                    lastError = null
                    break
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    lastError = error
                    RavenLog.w(TAG, "Engine download failed", error)
                }
            }
            if (lastError != null) throw lastError
            val target = installedFile(artifact)
            check(upscaleEngineFileMatches(temp, artifact)) { "Downloaded engine size mismatch" }
            synchronized(this) {
                context.ensureActive()
                AtomicFiles.publish(temp, target)
                check(upscaleEngineFileMatches(target, artifact)) { "Installed engine size mismatch" }
            }
            RavenLog.i(TAG, "AI upscale engine ready: ${artifact.libName} (${artifact.abi})")
        } finally {
            temp.delete()
        }
    }

    private suspend fun downloadAndVerify(url: String, artifact: UpscaleEngineEntry, temp: File) {
        val request = Request.Builder().url(url).build()
        executeExternalPublicGet(httpClient, request) { response ->
            check(response.isSuccessful) { "HTTP ${response.code}" }
            val body = response.body
            val total = body.contentLength().takeIf { it > 0L } ?: artifact.sizeBytes
            val context = currentCoroutineContext()
            if (body is NativeDrainableResponseBody && body.canDrainDirectly) {
                val lifetime = Job(context[Job])
                lifetime.invokeOnCompletion { cause -> if (cause != null) body.cancelNativeDrain() }
                val result = try {
                    body.drainToFile(
                        temp,
                        maxBytes = -1L,
                        expectedBytes = null,
                        computeSha256 = true,
                        allowEmpty = false,
                    )
                } finally {
                    lifetime.complete()
                }
                publish(UpscaleEngineState.Downloading(result.bytesWritten, total), context)
                check(result.sha256Hex.equals(artifact.sha256, ignoreCase = true)) {
                    "SHA-256 mismatch: expected ${artifact.sha256}, got ${result.sha256Hex}"
                }
                return@executeExternalPublicGet
            }
            val digest = MessageDigest.getInstance("SHA-256")
            body.byteStream().use { input ->
                temp.outputStream().use { output ->
                    ResponseStreams.transfer(
                        input, DigestOutputStream(output, digest), Long.MAX_VALUE, { context.ensureActive() },
                    ) { bytes -> publish(UpscaleEngineState.Downloading(bytes, total), context) }
                }
            }
            val actual = digest.digest().toDigestHex()
            check(actual.equals(artifact.sha256, ignoreCase = true)) {
                "SHA-256 mismatch: expected ${artifact.sha256}, got $actual"
            }
        }
    }

    private fun installedFile(artifact: UpscaleEngineEntry): File = File(engineRoot, artifact.libName)

    private companion object {
        const val TAG = "UpscaleEngineInstaller"
    }
}
