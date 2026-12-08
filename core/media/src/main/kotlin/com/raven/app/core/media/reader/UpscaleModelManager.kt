package com.raven.app.core.media.reader

import android.content.Context
import com.raven.app.core.common.log.RavenLog
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipFile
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
 * they are fetched from the Raven model channel, SHA-256 verified and unpacked into filesDir.
 */
class UpscaleModelManager internal constructor(
    private val modelRoot: File,
    private val cacheDir: File,
    private val catalog: UpscaleModelCatalog?,
    private val httpClient: OkHttpClient,
) {
    constructor(context: Context, httpClient: OkHttpClient) : this(
        modelRoot = File(context.applicationContext.filesDir, "raven_sr/models"),
        cacheDir = context.applicationContext.cacheDir,
        catalog = UpscaleModelCatalogLoader.load(context.applicationContext),
        httpClient = httpClient,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<UpscaleModelState>(UpscaleModelState.NotDownloaded)
    private var downloadJob: Job? = null

    val state: StateFlow<UpscaleModelState> = _state.asStateFlow()
    val model: UpscaleModelEntry? get() = catalog?.defaultModel()

    init {
        refresh()
    }

    fun refresh() {
        val entry = model ?: return
        if (downloadJob?.isActive == true) return
        val ready = readReady(entry)
        _state.value = if (ready != null) UpscaleModelState.Ready(ready) else UpscaleModelState.NotDownloaded
    }

    fun readyModel(): DownloadedUpscaleModel? = model?.let(::readReady)

    fun download() {
        val entry = model ?: return
        if (downloadJob?.isActive == true) return
        if (readReady(entry) != null) {
            refresh()
            return
        }
        downloadJob = scope.launch { downloadInternal(entry) }
    }

    fun delete() {
        downloadJob?.cancel()
        downloadJob = null
        model?.let { modelDir(it).deleteRecursively() }
        _state.value = UpscaleModelState.NotDownloaded
    }

    private suspend fun downloadInternal(entry: UpscaleModelEntry) {
        val total = entry.sizeBytes.coerceAtLeast(1L)
        _state.value = UpscaleModelState.Downloading(0L, total)
        val tempZip = File(cacheDir, "raven_sr_${entry.id}.zip")
        val tempDir = File(cacheDir, "raven_sr_${entry.id}_unpack")
        cacheDir.mkdirs()
        try {
            val urls = listOf(entry.url, entry.fallbackUrl).filter { it.isNotBlank() }
            check(urls.isNotEmpty()) { "No download URL configured" }
            var lastError: Throwable? = null
            for (url in urls) {
                try {
                    downloadAndVerify(url, entry, tempZip, total)
                    lastError = null
                    break
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Throwable) {
                    lastError = error
                    RavenLog.w(TAG, "Model download failed from $url", error)
                }
            }
            if (lastError != null) throw lastError

            tempDir.deleteRecursively()
            tempDir.mkdirs()
            unzipModel(tempZip, tempDir, entry)
            val target = modelDir(entry)
            target.parentFile?.mkdirs()
            target.deleteRecursively()
            if (!tempDir.renameTo(target)) {
                tempDir.copyRecursively(target, overwrite = true)
            }
            val ready = readReady(entry)
            check(ready != null) { "Downloaded model files are missing" }
            _state.value = UpscaleModelState.Ready(ready)
            RavenLog.i(TAG, "AI upscale model ready: ${entry.id}")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            RavenLog.w(TAG, "Unable to install AI upscale model ${entry.id}", error)
            _state.value = UpscaleModelState.Failed(error.message ?: "模型下载失败")
        } finally {
            tempZip.delete()
            tempDir.deleteRecursively()
        }
    }

    private suspend fun downloadAndVerify(
        url: String,
        entry: UpscaleModelEntry,
        tempZip: File,
        totalBytes: Long,
    ) {
        val request = Request.Builder().url(url).build()
        httpClient.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "HTTP ${response.code}" }
            val body = response.body
            val total = body.contentLength().takeIf { it > 0L } ?: totalBytes
            val digest = MessageDigest.getInstance("SHA-256")
            var downloaded = 0L
            body.byteStream().use { input ->
                tempZip.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        currentCoroutineContext().ensureActive()
                        digest.update(buffer, 0, read)
                        output.write(buffer, 0, read)
                        downloaded += read
                        _state.value = UpscaleModelState.Downloading(downloaded, total)
                    }
                }
            }
            val actual = digest.digest().joinToString("") { byte -> "%02X".format(byte) }
            check(actual.equals(entry.sha256, ignoreCase = true)) {
                "SHA-256 mismatch: expected ${entry.sha256}, got $actual"
            }
        }
    }

    private fun unzipModel(zipFile: File, targetDir: File, entry: UpscaleModelEntry) {
        ZipFile(zipFile).use { zip ->
            listOf(entry.paramName, entry.binName).forEach { name ->
                val zipEntry = zip.getEntry(name)
                    ?: zip.entries().asSequence().firstOrNull { it.name.endsWith("/$name") }
                check(zipEntry != null && !zipEntry.isDirectory && zipEntry.size <= MAX_MODEL_FILE_BYTES) {
                    "Model package does not contain $name"
                }
                val target = File(targetDir, name)
                zip.getInputStream(zipEntry).use { input ->
                    target.outputStream().use { output -> input.copyTo(output) }
                }
                check(target.length() > 0L) { "Extracted $name is empty" }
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
        const val MAX_MODEL_FILE_BYTES: Long = 64L * 1024L * 1024L
    }
}
