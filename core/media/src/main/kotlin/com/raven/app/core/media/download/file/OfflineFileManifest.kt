package com.raven.app.core.media.download.file

import com.raven.app.core.media.download.withDownloadFallback
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.TagRef
import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One persisted audio track or novel chapter inside a file download folder. */
@Serializable
data class OfflineFileUnit(
    val key: String,
    val fileName: String = "",
    val url: String = "",
    val label: String = "",
    val expectedBytes: Long? = null,
)

/**
 * Portable manifest written next to audio and novel downloads, so offline detail pages keep the
 * work metadata and unit titles without Room or site access.
 */
@Serializable
data class OfflineFileManifest(
    val siteId: String,
    val mediaId: String,
    val kind: String,
    val title: String,
    val coverUrl: String = "",
    val groupName: String = "",
    val url: String = "",
    val description: String = "",
    val authors: List<AuthorRef> = emptyList(),
    val tags: List<TagRef> = emptyList(),
    val units: List<OfflineFileUnit> = emptyList(),
)

internal const val OFFLINE_FILE_MANIFEST_NAME: String = "raven-download.json"
private const val MAX_OFFLINE_FILE_MANIFEST_BYTES: Long = 2L * 1024L * 1024L

internal val offlineFileManifestJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

internal fun readOfflineFileManifest(folderPath: String?): OfflineFileManifest? {
    if (folderPath.isNullOrBlank()) return null
    val file = File(folderPath, OFFLINE_FILE_MANIFEST_NAME)
    if (!file.isFile || file.length() !in 1L..MAX_OFFLINE_FILE_MANIFEST_BYTES) return null
    return decodeDownloadManifest(file)
}

internal fun decodeDownloadManifest(file: File): OfflineFileManifest? {
    if (!file.isFile) return null
    return withDownloadFallback("OfflineFileManifest", "Unable to read offline file manifest", null) {
        offlineFileManifestJson.decodeFromString(OfflineFileManifest.serializer(), file.readText())
    }
}
