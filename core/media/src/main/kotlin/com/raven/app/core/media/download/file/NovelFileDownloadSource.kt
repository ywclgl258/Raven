package com.raven.app.core.media.download.file

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.media.storage.AtomicFiles
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.NovelChapterContent
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.Json

/**
 * Downloads a novel chapter by parsing it through the owning site plugin, then writes the parsed
 * JSON block list into the target file. The reader consumes the same format from its cache.
 */
class NovelFileDownloadSource(
    private val sites: SiteRegistry,
    private val json: Json = Json { ignoreUnknownKeys = true; encodeDefaults = true },
) : FileDownloadSource {
    override fun supports(kind: DownloadKind): Boolean = kind == DownloadKind.NOVEL

    override suspend fun fetch(siteId: SiteId, unit: FileUnit, target: File): Boolean {
        val source = sites.get(siteId)?.novelSource ?: return false
        return try {
            val content: NovelChapterContent = source.loadChapterContent(unit.url)
            currentCoroutineContext().ensureActive()
            AtomicFiles.writeText(target, json.encodeToString(NovelChapterContent.serializer(), content))
            true
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: SiteException) {
            throw failure
        } catch (error: Exception) {
            RavenLog.w("FileDownload", "Novel chapter download failed", error)
            false
        }
    }
}
