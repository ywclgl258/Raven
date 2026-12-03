package com.raven.app.feature.settings

import com.raven.app.core.database.model.WebDavAutoSyncState
import com.raven.app.core.model.RavenBackupPayload
import com.raven.app.core.model.Shelf
import java.io.IOException
import java.io.OutputStream
import java.security.DigestOutputStream
import java.security.MessageDigest
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.encodeToStream
import okhttp3.HttpUrl
import okhttp3.Request
import okhttp3.Response

internal data class WebDavRemoteRevision(val url: HttpUrl, val exists: Boolean, val etag: String?) {
    val hasWritePrecondition: Boolean get() = !exists || etag != null

    // Explicit overwrite may replace an existing file on a DAV server without a strong
    // validator. Creation and every known revision still use an atomic precondition.
    fun applyWritePrecondition(builder: Request.Builder): Request.Builder = builder.apply {
        etag?.let { header("If-Match", it) }
        if (!exists) header("If-None-Match", "*")
    }

    fun requireAcknowledgedBy(state: WebDavAutoSyncState) {
        if (exists && !state.acknowledgesRemoteVersion(webDavResourceKey(url), etag)) {
            throw RemoteChangedException()
        }
    }
}

internal fun WebDavAutoSyncState.acknowledgesRemoteVersion(resourceKey: String, etag: String?): Boolean =
    etag != null && remoteEtag == etag && remoteResourceKey == resourceKey

internal fun Response.toRemoteRevision(): WebDavRemoteRevision = when {
    code == 404 -> WebDavRemoteRevision(request.url, exists = false, etag = null)
    isSuccessful -> WebDavRemoteRevision(request.url, exists = true, etag = strongEtag())
    else -> throw IOException("无法检查远端备份 (HTTP $code)")
}

internal fun Response.strongEtag(): String? = header("ETag")?.takeIf { STRONG_ETAG.matches(it) }

internal fun webDavResourceKey(url: HttpUrl): String = sha256(url.toString())

internal fun webDavTargetKey(url: HttpUrl, username: String): String = sha256("$url\n$username")

private fun sha256(value: String): String =
    MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8)).toHexString()

internal fun String.hasCurrentWebDavFingerprintFormat(): Boolean = startsWith(FINGERPRINT_PREFIX)

@OptIn(ExperimentalSerializationApi::class)
internal fun webDavContentFingerprint(payload: RavenBackupPayload): String {
    // Check timestamps change during quiet background refreshes. Exclude those and export
    // timestamps from change detection while preserving them in the uploaded snapshot.
    val comparable = payload.copy(
        exportedAt = 0L,
        appVersion = "",
        shelves = payload.shelves.map { shelf ->
            if (shelf.id == Shelf.WATCH_LATER_ID && shelf.createdAt == payload.exportedAt &&
                shelf.modifiedAt == payload.exportedAt
            ) shelf.copy(createdAt = 0L, modifiedAt = 0L) else shelf
        },
        tagSubscriptions = payload.tagSubscriptions.map {
            it.copy(lastCheckedAt = null, avgUpdateIntervalMs = null, nextCheckAfterMs = null)
        },
        seriesFollows = payload.seriesFollows.map { it.copy(lastCheckedAt = null) },
        savedSearches = payload.savedSearches.map { it.copy(lastCheckedAt = null) },
    )
    val digest = MessageDigest.getInstance("SHA-256")
    val sink = object : OutputStream() {
        override fun write(value: Int) = Unit
        override fun write(bytes: ByteArray, offset: Int, length: Int) = Unit
    }
    Json.encodeToStream(RavenBackupPayload.serializer(), comparable, DigestOutputStream(sink, digest))
    return FINGERPRINT_PREFIX + digest.digest().toHexString()
}

internal class RemoteChangedException : IOException("远端备份版本需要确认，请先拉取并预览合并，或确认覆盖。")

private const val FINGERPRINT_PREFIX = "v2:"
private val STRONG_ETAG = Regex("\"[!#-~]*\"")
