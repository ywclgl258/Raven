@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.download.file

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.media.playback.MediaTransportDataSourceFactory
import com.raven.app.core.media.storage.AtomicFiles
import com.raven.app.core.model.DownloadKind
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Streams an audio track into a local file using the shared media transport (headers/redirects). */
class AudioFileDownloadSource(
    private val transport: MediaTransportDataSourceFactory,
) : FileDownloadSource {
    override fun supports(kind: DownloadKind): Boolean = kind == DownloadKind.AUDIO

    override suspend fun fetch(siteId: com.raven.app.core.model.SiteId, unit: FileUnit, target: File): Boolean {
        val temp = File(target.parentFile, "${target.name}.part")
        try {
            val source = transport.createFactory(siteId = siteId, extraHeaders = unit.headers).createDataSource()
            val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
                if (cause != null) runCatching { source.close() }
            }
            try {
                source.open(androidx.media3.datasource.DataSpec.Builder().setUri(unit.url).setKey(unit.url).build())
                temp.parentFile?.mkdirs()
                temp.outputStream().use { output ->
                    val buffer = ByteArray(BUFFER_SIZE)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = source.read(buffer, 0, buffer.size)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                    }
                }
            } finally {
                cancelHandle?.dispose()
                runCatching { source.close() }.onFailure { RavenLog.w("FileDownload", "Audio source close failed", it) }
            }
            currentCoroutineContext().ensureActive()
            if (temp.length() == 0L) throw IOException("音频内容为空")
            if (unit.expectedBytes != null && unit.expectedBytes != temp.length()) throw IOException("音频长度不符")
            AtomicFiles.publish(temp, target)
            return target.isFile && target.length() > 0L
        } catch (error: IOException) {
            currentCoroutineContext().ensureActive()
            RavenLog.w("FileDownload", "Audio unit download failed", error)
            return false
        } finally {
            temp.delete()
        }
    }

    private companion object {
        const val BUFFER_SIZE: Int = 64 * 1024
    }
}
