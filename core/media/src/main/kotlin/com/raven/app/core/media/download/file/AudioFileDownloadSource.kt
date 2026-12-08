@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.download.file

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.media.playback.MediaTransportDataSourceFactory
import com.raven.app.core.model.DownloadKind
import java.io.File
import java.io.IOException

/** Streams an audio track into a local file using the shared media transport (headers/redirects). */
class AudioFileDownloadSource(
    private val transport: MediaTransportDataSourceFactory,
) : FileDownloadSource {
    override fun supports(kind: DownloadKind): Boolean = kind == DownloadKind.AUDIO

    override suspend fun fetch(siteId: com.raven.app.core.model.SiteId, unit: FileUnit, target: File): Boolean {
        val temp = File(target.parentFile, "${target.name}.part")
        try {
            val source = transport.createFactory(siteId = siteId, extraHeaders = unit.headers).createDataSource()
            try {
                source.open(androidx.media3.datasource.DataSpec.Builder().setUri(unit.url).setKey(unit.url).build())
                temp.parentFile?.mkdirs()
                temp.outputStream().use { output ->
                    val buffer = ByteArray(BUFFER_SIZE)
                    while (true) {
                        val read = source.read(buffer, 0, buffer.size)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                    }
                }
            } finally {
                runCatching { source.close() }.onFailure { RavenLog.w("FileDownload", "Audio source close failed", it) }
            }
            if (target.exists()) target.delete()
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
            return target.isFile && target.length() > 0L
        } catch (error: IOException) {
            RavenLog.w("FileDownload", "Audio unit download failed", error)
            temp.delete()
            return false
        }
    }

    private companion object {
        const val BUFFER_SIZE: Int = 64 * 1024
    }
}
