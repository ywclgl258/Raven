package com.raven.app.core.media.storage

import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

/**
 * Portable disk sidecar surviving uninstall/reinstall so downloads recover without Room/Media3 DBs.
 */
@Serializable
data class DiskSidecarRecord(
    val schema: Int = SCHEMA_VERSION,
    val kind: DownloadKind,
    val siteId: SiteId,
    val mediaId: String,
    val quality: String = "",
    val cacheKey: String = "",
    val title: String = "",
    val url: String = "",
    val coverUrl: String = "",
    val durationSeconds: Int? = null,
    val totalPages: Int = 0,
    val completedPages: Int = 0,
    val bytes: Long = 0L,
    val updatedAt: Long = 0L,
    val status: DownloadStatus = DownloadStatus.COMPLETED,
    val detail: String = "",
    val versionCode: Int = 0,
    val tags: List<TagRef> = emptyList(),
    val authors: List<AuthorRef> = emptyList(),
    val description: String = "",
    @Transient val sourceRoot: String = "",
    @Transient val intactSelection: List<Int> = emptyList(),
    /** Pages the user explicitly picked, even when not all of them are on disk yet. */
    @Transient val declaredSelection: List<Int> = emptyList(),
    /** Verified page indices of a partial book, used to count progress for a selected subset. */
    @Transient val validPages: List<Int> = emptyList(),
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val isSiteDownload: Boolean? = null,
) {
    val compositeDownloadId: String
        get() = if (kind == DownloadKind.VIDEO) {
            "${siteId.value}:$mediaId:$quality"
        } else {
            "${siteId.value}:$mediaId"
        }

    companion object {
        const val SCHEMA_VERSION: Int = 1
    }
}
