package com.raven.app.core.media.reader

import android.content.Context
import com.raven.app.core.common.NativeDrainableResponseBody
import com.raven.app.core.common.ResponseLimitExceeded
import com.raven.app.core.common.ResponseStreams
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.media.storage.AtomicFiles
import com.raven.app.core.media.storage.toDigestHex
import com.raven.app.core.network.executeExternalPublicGet
import java.io.File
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

sealed interface UpscaleModelState {
    data object NotDownloaded : UpscaleModelState
    data class Downloading(val downloadedBytes: Long, val totalBytes: Long) : UpscaleModelState
    data class Ready(val model: DownloadedUpscaleModel) : UpscaleModelState
    data class Failed(val message: String) : UpscaleModelState
}

data class DownloadedUpscaleModel(
    val entry: UpscaleModelEntry,
    val paramPath: String,
    val binPath: String,
)

/**
 * On-demand downloader for AI upscale models. Model packages are never bundled with the APK;
 * they are fetched from the upstream release, SHA-256 verified and unpacked into filesDir.
 */
class UpscaleModelManager internal constructor(
    private val modelRoot: File,
    private val cacheDir: File,
    private val catalog: UpscaleModelCatalog?,
    private val httpClient: RavenHttpClient,
) {
    constructor(context: Context, httpClient: RavenHttpClient) : this(
        modelRoot = File(context.applicationContext.filesDir, "raven_sr/models"),
        cacheDir = context.applicationContext.cacheDir,
        catalog = UpscaleModelCatalogLoader.load(context.applicationContext),
        httpClient = httpClient,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<UpscaleModelState>(UpscaleModelState.NotDownloaded)
    private var downloadJob: Job? = null

    val state: StateFlow<UpscaleModelState> = _state.asStateFlow()
    private val entries = catalog?.models.orEmpty()
    val packageSizeBytes = entries.sumOf { it.sizeBytes }
    val model: UpscaleModelEntry? get() = catalog?.defaultModel()

    init {
        refresh()
    }

    @Synchronized
    fun refresh() {
        if (downloadJob?.isActive == true) return
        val ready = model?.let(::readReady)
        _state.value = if (ready != null && entries.all { readReady(it) != null }) {
            UpscaleModelState.Ready(ready)
        } else {
            UpscaleModelState.NotDownloaded
        }
    }

    fun readyModel(scale: Int = 2): DownloadedUpscaleModel? {
        if (_state.value !is UpscaleModelState.Ready) return null
        return entries.firstOrNull { it.scale == scale }?.let(::readReady)
    }

    @Synchronized
    fun download() {
        if (downloadJob?.isActive == true || model == null) return
        downloadJob = scope.launch { downloadInternal() }
    }

    @Synchronized
    fun delete() {
        downloadJob?.cancel()
        downloadJob = null
        if (!modelRoot.deleteRecursively()) RavenLog.w(TAG, "Unable to remove all model files")
        _state.value = UpscaleModelState.NotDownloaded
    }

    private suspend fun downloadInternal() {
        var done = 0L
        try {
            for (entry in entries) {
                if (readReady(entry) == null) install(entry, done)
                done += entry.sizeBytes
            }
            val ready = checkNotNull(model?.let(::readReady))
            publish(UpscaleModelState.Ready(ready))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            RavenLog.w(TAG, "Unable to install QuickSRNet", error)
            publish(UpscaleModelState.Failed(error.message ?: "模型下载失败"))
        }
    }

    private suspend fun publish(state: UpscaleModelState) = publish(state, currentCoroutineContext())

    private fun publish(state: UpscaleModelState, context: CoroutineContext) {
        synchronized(this) {
            context.ensureActive()
            // A StateFlow collector can retry inline before this coroutine returns.
            if (state is UpscaleModelState.Ready || state is UpscaleModelState.Failed) downloadJob = null
            _state.value = state
        }
    }

    private suspend fun install(entry: UpscaleModelEntry, done: Long) {
        publish(UpscaleModelState.Downloading(done, packageSizeBytes))
        cacheDir.mkdirs()
        val checkpoint = File.createTempFile("quick", ".zip", cacheDir)
        val staging = File(cacheDir, "${checkpoint.name}.tmp")
        try {
            downloadAndVerify(entry, checkpoint, done)
            check(staging.mkdir())
            installQuickSrNet(checkpoint, staging, entry)
            val context = currentCoroutineContext()
            synchronized(this) {
                context.ensureActive()
                AtomicFiles.publishDirectory(staging, modelDir(entry), "无法安装 ${entry.displayName}")
            }
        } finally {
            checkpoint.delete()
            staging.deleteRecursively()
        }
    }

    private suspend fun downloadAndVerify(entry: UpscaleModelEntry, tempZip: File, done: Long) {
        val request = Request.Builder().url(entry.url).build()
        executeExternalPublicGet(httpClient, request) { response ->
            check(response.isSuccessful) { "HTTP ${response.code}" }
            val body = response.body
            val context = currentCoroutineContext()
            if (body is NativeDrainableResponseBody && body.canDrainDirectly) {
                val lifetime = Job(context[Job])
                lifetime.invokeOnCompletion { cause -> if (cause != null) body.cancelNativeDrain() }
                val result = try {
                    try {
                        body.drainToFile(
                            tempZip,
                            maxBytes = entry.sizeBytes,
                            expectedBytes = entry.sizeBytes,
                            computeSha256 = true,
                            allowEmpty = false,
                        )
                    } catch (error: ResponseLimitExceeded) {
                        throw IllegalStateException("模型文件过大", error)
                    }
                } finally {
                    lifetime.complete()
                }
                publish(UpscaleModelState.Downloading(done + result.bytesWritten, packageSizeBytes), context)
                check(result.bytesWritten == entry.sizeBytes && result.sha256Hex.equals(entry.sha256, ignoreCase = true)) {
                    "SHA-256 mismatch: expected ${entry.sha256}, got ${result.sha256Hex}"
                }
                return@executeExternalPublicGet
            }
            val digest = MessageDigest.getInstance("SHA-256")
            val downloaded = tempZip.outputStream().use { output ->
                try {
                    ResponseStreams.transfer(
                        body.byteStream(), DigestOutputStream(output, digest), entry.sizeBytes,
                        { context.ensureActive() },
                    ) { bytes -> publish(UpscaleModelState.Downloading(done + bytes, packageSizeBytes), context) }
                } catch (error: ResponseLimitExceeded) {
                    throw IllegalStateException("模型文件过大", error)
                }
            }
            val actual = digest.digest().toDigestHex()
            check(downloaded == entry.sizeBytes && actual.equals(entry.sha256, ignoreCase = true)) {
                "SHA-256 mismatch: expected ${entry.sha256}, got $actual"
            }
        }
    }

    private fun readReady(entry: UpscaleModelEntry): DownloadedUpscaleModel? {
        val dir = modelDir(entry)
        val param = File(dir, entry.paramName)
        val bin = File(dir, entry.binName)
        if (param.length() <= 0L || bin.length() <= 0L) return null
        return DownloadedUpscaleModel(entry, param.absolutePath, bin.absolutePath)
    }

    private fun modelDir(entry: UpscaleModelEntry): File = File(modelRoot, entry.id)

    private companion object {
        const val TAG = "UpscaleModelManager"
    }
}
