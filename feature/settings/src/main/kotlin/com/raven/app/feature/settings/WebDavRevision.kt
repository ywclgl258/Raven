package com.raven.app.feature.settings

import com.raven.app.core.common.RustParsers
import com.raven.app.core.database.model.WebDavAutoSyncState
import com.raven.app.core.model.RavenBackupPayload
import com.raven.app.core.model.Shelf
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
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

private fun checkRevision(tag: String, resource: String = "", state: WebDavAutoSyncState? = null) =
    checkNotNull(RustParsers.request(639, {
        text(tag)
        text(state?.remoteEtag.orEmpty())
        text(resource)
        text(state?.remoteResourceKey.orEmpty())
    }) { flag() to flag() }) { "无法核对 WebDAV 版本" }

internal fun WebDavAutoSyncState.acknowledgesRemoteVersion(resourceKey: String, etag: String?): Boolean =
    etag != null && checkRevision(etag, resourceKey, this).second

internal fun WebDavRemoteRevision.isConflict(status: Int): Boolean =
    checkNotNull(RustParsers.request(640, {
        flag(hasWritePrecondition)
        int(status)
    }) { flag() }) { "无法核对 WebDAV 写入状态" }

internal fun Response.toRemoteRevision(): WebDavRemoteRevision = when {
    code == 404 -> WebDavRemoteRevision(request.url, exists = false, etag = null)
    isSuccessful -> WebDavRemoteRevision(request.url, exists = true, etag = strongEtag())
    else -> throw IOException("无法检查远端备份 (HTTP $code)")
}

internal fun Response.strongEtag(): String? = headers("ETag").singleOrNull()?.takeIf { checkRevision(it).first }

internal fun webDavResourceKey(url: HttpUrl): String = sha256(url.toString())

internal fun webDavTargetKey(url: HttpUrl, username: String): String = sha256("$url\n$username")

private fun sha256(value: String): String =
    MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8)).toHexString()

internal fun String.hasCurrentWebDavFingerprintFormat(): Boolean = startsWith(FINGERPRINT_PREFIX)

private fun RavenBackupPayload.webDavComparable(): RavenBackupPayload {
    // Check timestamps change during quiet background refreshes. Exclude those and export
    // timestamps from change detection while preserving them in the uploaded snapshot.
    return copy(
        exportedAt = 0L,
        appVersion = "",
        shelves = shelves.map { shelf ->
            if (shelf.id == Shelf.WATCH_LATER_ID && shelf.createdAt == exportedAt &&
                shelf.modifiedAt == exportedAt
            ) shelf.copy(createdAt = 0L, modifiedAt = 0L) else shelf
        },
        tagSubscriptions = tagSubscriptions.map {
            it.copy(lastCheckedAt = null, avgUpdateIntervalMs = null, nextCheckAfterMs = null)
        },
        seriesFollows = seriesFollows.map { it.copy(lastCheckedAt = null) },
        savedSearches = savedSearches.map { it.copy(lastCheckedAt = null) },
    )
}

private class WebDavDigest : OutputStream() {
    private val digest = MessageDigest.getInstance("SHA-256")
    override fun write(value: Int) = digest.update(value.toByte())
    override fun write(bytes: ByteArray, offset: Int, length: Int) = digest.update(bytes, offset, length)
    fun writeJson(text: String) = write(text.encodeToByteArray())
    fun finish(): String = FINGERPRINT_PREFIX + digest.digest().toHexString()
}

@OptIn(ExperimentalSerializationApi::class)
internal fun webDavContentFingerprint(payload: RavenBackupPayload): String {
    val digest = WebDavDigest()
    Json.encodeToStream(RavenBackupPayload.serializer(), payload.webDavComparable(), digest)
    return digest.finish()
}

/** Recreate the compact v2 JSON in declaration order, omitting default (empty) collections. */
@OptIn(ExperimentalSerializationApi::class)
internal class WebDavPreviewFingerprint(private val metadata: RavenBackupPayload) {
    private val digest = WebDavDigest()
    private val descriptor = RavenBackupPayload.serializer().descriptor
    private val mapsIndex = descriptor.getElementIndex("siteLanguages")
    private var currentIndex = -1

    init {
        val header = metadata.copy(siteLanguages = emptyMap(), settings = emptyMap()).webDavComparable()
        digest.writeJson(Json.encodeToString(RavenBackupPayload.serializer(), header).dropLast(1))
    }

    fun append(name: String, page: RavenBackupPayload) {
        val index = descriptor.getElementIndex(name)
        require(index >= 0 && index >= currentIndex) { "Invalid WebDAV backup collection order" }
        if (index == currentIndex) {
            digest.write(','.code)
        } else {
            advanceTo(index)
            digest.writeJson(",\"$name\":[")
        }
        PageBytes().use { bytes ->
            Json.encodeToStream(RavenBackupPayload.serializer(), page.webDavComparable(), bytes)
            bytes.writeRowsTo(digest, name)
        }
    }

    fun finish(): String {
        advanceTo(descriptor.elementsCount)
        digest.write('}'.code)
        return digest.finish()
    }

    private fun advanceTo(index: Int) {
        check(index > currentIndex)
        if (currentIndex >= 0) digest.write(']'.code)
        if (currentIndex < mapsIndex && index > mapsIndex) {
            if (metadata.siteLanguages.isNotEmpty()) {
                digest.writeJson(",\"siteLanguages\":")
                Json.encodeToStream(metadata.siteLanguages, digest)
            }
            if (metadata.settings.isNotEmpty()) {
                digest.writeJson(",\"settings\":")
                Json.encodeToStream(metadata.settings, digest)
            }
        }
        currentIndex = index
    }

    // Each native page has exactly one non-empty list. Strip only the fixed wrapper,
    // leaving escaped strings, nested arrays and numeric representations untouched.
    private class PageBytes : ByteArrayOutputStream() {
        fun writeRowsTo(digest: WebDavDigest, name: String) {
            val prefix = """{"exportedAt":0,"$name":[""".encodeToByteArray()
            require(count > prefix.size + 2 && prefix.indices.all { buf[it] == prefix[it] } &&
                buf[count - 2] == ']'.code.toByte() && buf[count - 1] == '}'.code.toByte()
            ) { "Invalid WebDAV backup page" }
            digest.write(buf, prefix.size, count - prefix.size - 2)
        }

        override fun close() {
            buf.fill(0)
            super.close()
        }
    }
}

internal class RemoteChangedException : IOException("远端备份版本需要确认，请先拉取并预览合并，或确认覆盖。")

private const val FINGERPRINT_PREFIX = "v2:"
