package com.raven.app.core.media.download.file

import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef

/** One file (audio track) or one logical chapter (novel) inside a multi-unit offline download. */
data class FileUnit(
    val key: String,
    val fileName: String,
    val url: String = "",
    val headers: Map<String, String> = emptyMap(),
    val expectedBytes: Long? = null,
    /** Human-readable chapter or track title shown on offline detail pages. */
    val label: String = "",
)

/** Declarative description used to enqueue an audio/novel download into the shared download system. */
data class FileDownloadSpec(
    val siteId: SiteId,
    val mediaId: String,
    val kind: DownloadKind,
    val title: String,
    val coverUrl: String = "",
    val groupName: String = "",
    val units: List<FileUnit>,
    /** Canonical work page URL; [FileUnit.url] may be a chapter or stream URL. */
    val url: String = "",
    val tags: List<TagRef> = emptyList(),
    val authors: List<AuthorRef> = emptyList(),
    val description: String = "",
)

/** Fetches one unit into [target]; returns false to mark the whole download failed. */
interface FileDownloadSource {
    suspend fun fetch(siteId: com.raven.app.core.model.SiteId, unit: FileUnit, target: java.io.File): Boolean

    /** Called when the engine cannot resolve a source for the download kind. */
    fun supports(kind: DownloadKind): Boolean
}
