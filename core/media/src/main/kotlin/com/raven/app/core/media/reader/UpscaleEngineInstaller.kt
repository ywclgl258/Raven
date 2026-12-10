package com.raven.app.core.media.reader

import android.content.Context
import android.os.Build
import com.raven.app.core.common.log.RavenLog
import java.io.File
import java.security.MessageDigest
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
import okhttp3.OkHttpClient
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
    private val httpClient: OkHttpClient,
) {
    constructor(context: Context, httpClient: OkHttpClient) : this(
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

    fun refresh() {
        if (downloadJob?.isActive == true) return
        _state.value = if (installedPath() != null) UpscaleEngineState.Ready else UpscaleEngineState.NotInstalled
    }

    /** Absolute path of the verified engine, or null when it is missing or incomplete. */
    fun installedPath(): String? {
        val artifact = entry ?: return null
        val target = installedFile(artifact)
        return if (upscaleEngineFileMatches(target, artifact)) target.absolutePath else null
    }

    fun download() {
        val artifact = entry ?: return
        if (downloadJob?.isActive == true) return
        if (installedPath() != null) {
            refresh()
            return
        }
        downloadJob = scope.launch { install(artifact) }
    }

    fun delete() {
        downloadJob?.cancel()
        downloadJob = null
        entry?.let { installedFile(it).delete() }
        _state.value = UpscaleEngineState.NotInstalled
    }

    private suspend fun install(artifact: UpscaleEngineEntry) {
        val total = artifact.sizeBytes.coerceAtLeast(1L)
        _state.value = UpscaleEngineState.Downloading(0L, total)
        val temp = File(cacheDir, "${artifact.libName}.part")
        cacheDir.mkdirs()
        try {
            check(artifact.urls.isNotEmpty()) { "No engine download URL configured" }
            var lastError: Throwable? = null
            for (url in artifact.urls) {
                try {
                    downloadAndVerify(url, artifact, temp)
                    lastError = null
                    break
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Throwable) {
                    lastError = error
                    RavenLog.w(TAG, "Engine download failed from $url", error)
                }
            }
            if (lastError != null) throw lastError
            val target = installedFile(artifact)
            target.parentFile?.mkdirs()
            target.delete()
            check(temp.renameTo(target)) { "Unable to install ${artifact.libName}" }
            check(upscaleEngineFileMatches(target, artifact)) { "Installed engine size mismatch" }
            _state.value = UpscaleEngineState.Ready
            RavenLog.i(TAG, "AI upscale engine ready: ${artifact.libName} (${artifact.abi})")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            RavenLog.w(TAG, "Unable to install AI upscale engine", error)
            _state.value = UpscaleEngineState.Failed(error.message ?: "引擎下载失败")
        } finally {
            temp.delete()
        }
    }

    private suspend fun downloadAndVerify(url: String, artifact: UpscaleEngineEntry, temp: File) {
        val request = Request.Builder().url(url).build()
        httpClient.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "HTTP ${response.code}" }
            val body = response.body
            val total = body.contentLength().takeIf { it > 0L } ?: artifact.sizeBytes
            val digest = MessageDigest.getInstance("SHA-256")
            var downloaded = 0L
            body.byteStream().use { input ->
                temp.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        currentCoroutineContext().ensureActive()
                        digest.update(buffer, 0, read)
                        output.write(buffer, 0, read)
                        downloaded += read
                        _state.value = UpscaleEngineState.Downloading(downloaded, total)
                    }
                }
            }
            val actual = digest.digest().joinToString("") { byte -> "%02X".format(byte) }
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
