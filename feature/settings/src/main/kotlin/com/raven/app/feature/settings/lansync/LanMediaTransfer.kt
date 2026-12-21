package com.raven.app.feature.settings.lansync

import com.raven.app.core.common.ResponseStreams
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.SiteId
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.security.DigestInputStream
import java.security.MessageDigest
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.Serializable

@Serializable
data class LanMediaOffer(
    val offerId: String,
    val kind: DownloadKind,
    val siteId: SiteId,
    val mediaId: String,
    val title: String,
    val quality: String = "",
    val totalBytes: Long = 0,
) {
    internal val downloadId: String
        get() = if (kind == DownloadKind.VIDEO) "${siteId.value}:$mediaId:$quality" else "${siteId.value}:$mediaId"

    internal fun validate(knownSource: (SiteId) -> Boolean = { it.isKnown }) {
        requireMedia(knownSource(siteId) && !siteId.isLocal && !siteId.isGlobal, "站点标识无效")
        requireMedia(mediaId.length in 1..512 && mediaId.none(Char::isISOControl), "媒体标识无效")
        requireMedia(quality.length <= 128 && ':' !in quality && quality.none(Char::isISOControl), "清晰度标识无效")
        requireMedia((kind == DownloadKind.VIDEO) == quality.isNotBlank(), "媒体类型与清晰度不符")
        requireMedia(title.length <= 512 && totalBytes in 0..MAX_MEDIA_BYTES, "媒体摘要超限")
        requireMedia(offerId == mediaOfferId(kind, siteId, mediaId, quality), "媒体标识不符")
    }
}

internal fun mediaOfferId(kind: DownloadKind, siteId: SiteId, mediaId: String, quality: String): String =
    StorageRootManager.sha256Hex("${kind.name}|${siteId.value}|${mediaId.length}|$mediaId|$quality")

/** One file inside a gallery package. Paths are relative to the book folder. */
@Serializable
internal data class LanMediaFileEntry(val relativePath: String, val sizeBytes: Long)

@Serializable
internal data class LanMediaHeader(val offer: LanMediaOffer, val bytes: Long, val sha256: String)

internal const val MEDIA_TIMEOUT_MS = 300_000
internal const val MEDIA_CHUNK_BYTES = 1024 * 1024
internal const val MAX_MEDIA_BYTES = 64L * 1024 * 1024 * 1024
internal const val MAX_MEDIA_OFFERS = 4096
private const val CHUNK_OFFSET_BYTES = Long.SIZE_BYTES
private const val CATALOG: Byte = 8
private const val SELECTION: Byte = 9
private const val BEGIN: Byte = 10
internal const val RESUME: Byte = 11
internal const val MEDIA_CHUNK_FRAME: Byte = 12
private const val COMMITTED: Byte = 13

/** Closing the package removes the temporary export. */
class LanMediaExport(val file: File) : AutoCloseable {
    override fun close() { file.delete() }
}

interface LanMediaSource {
    val knownSource: (SiteId) -> Boolean get() = { it.isKnown }
    suspend fun offers(): List<LanMediaOffer>
    suspend fun export(offer: LanMediaOffer): LanMediaExport
}

interface LanMediaDestination {
    val knownSource: (SiteId) -> Boolean get() = { it.isKnown }
    suspend fun receive(peerId: String, offer: LanMediaOffer, block: suspend (File) -> Unit)
    suspend fun install(offer: LanMediaOffer, payload: File)
}

internal suspend fun sendMedia(channel: LanMediaChannel, source: LanMediaSource): Int {
    val offers = source.offers()
    val byId = indexValidatedOffers(offers, source.knownSource)
    channel.send(CATALOG, offers)
    val selection = channel.receive<List<String>>(SELECTION)
    requireMedia(selection.size <= offers.size && selection.toSet().size == selection.size, "媒体选择无效")
    for (id in selection) {
        currentCoroutineContext().ensureActive()
        val offer = byId[id] ?: throw LanSyncException(LanSyncErrorCode.MEDIA_NOT_FOUND, "选中的下载已不可用")
        source.export(offer).use { export -> sendMediaPayload(channel, offer, export.file) }
    }
    return selection.size
}

private suspend fun sendMediaPayload(channel: LanMediaChannel, offer: LanMediaOffer, file: File) {
    val bytes = file.length()
    requireMedia(bytes in 1..MAX_MEDIA_BYTES, "媒体包大小无效")
    channel.send(BEGIN, LanMediaHeader(offer, bytes, mediaSha256(file)))
    val start = channel.receive<Long>(RESUME)
    requireMedia(validResumeOffset(start, bytes), "断点位置无效")
    RandomAccessFile(file, "r").use { input ->
        input.seek(start)
        var offset = start
        val chunk = ByteArray(CHUNK_OFFSET_BYTES + MEDIA_CHUNK_BYTES)
        val header = ByteBuffer.wrap(chunk)
        while (offset < bytes) {
            currentCoroutineContext().ensureActive()
            val size = minOf(MEDIA_CHUNK_BYTES.toLong(), bytes - offset).toInt()
            header.putLong(0, offset)
            input.readFully(chunk, CHUNK_OFFSET_BYTES, size)
            val frame = if (size == MEDIA_CHUNK_BYTES) chunk else chunk.copyOf(CHUNK_OFFSET_BYTES + size)
            channel.write(MEDIA_CHUNK_FRAME, frame)
            offset += size
        }
    }
    requireMedia(channel.receive<String>(COMMITTED) == offer.offerId, "对端媒体保存确认无效")
}

internal suspend fun receiveSelectedMedia(
    channel: LanMediaChannel,
    destination: LanMediaDestination,
    peerId: String,
    choose: suspend (List<LanMediaOffer>) -> Set<String>,
): Int {
    val offers = channel.receive<List<LanMediaOffer>>(CATALOG)
    val byId = indexValidatedOffers(offers, destination.knownSource)
    val selection = choose(offers).toList()
    requireMedia(selection.all(byId::containsKey), "媒体选择无效")
    channel.send(SELECTION, selection)
    for (id in selection) {
        currentCoroutineContext().ensureActive()
        val header = channel.receive<LanMediaHeader>(BEGIN)
        val offer = byId.getValue(id)
        requireMedia(header.offer == offer && header.bytes in 1..MAX_MEDIA_BYTES && header.sha256.isSha256(), "媒体包与所选条目不符")
        destination.receive(peerId, offer) { staging ->
            receiveMediaPayload(channel, header, staging)
            destination.install(offer, staging)
        }
        channel.send(COMMITTED, id)
    }
    return selection.size
}

private fun indexValidatedOffers(offers: List<LanMediaOffer>, knownSource: (SiteId) -> Boolean): Map<String, LanMediaOffer> {
    requireMedia(offers.size <= MAX_MEDIA_OFFERS, "离线媒体清单超限")
    offers.forEach { it.validate(knownSource) }
    val byId = offers.associateBy { it.offerId }
    requireMedia(byId.size == offers.size, "媒体清单包含重复条目")
    return byId
}

/** A partial last write is truncated to the preceding full chunk on restart. */
internal suspend fun receiveMediaPayload(channel: LanMediaChannel, header: LanMediaHeader, staging: File) {
    val parent = staging.parentFile ?: throw LanSyncException(LanSyncErrorCode.VALIDATION_FAILED, "媒体暂存目录无效")
    val prefixFile = File(parent, "${staging.name}.sha256")
    requireMedia(StorageRootManager.directChild(parent, prefixFile), "媒体暂存目录无效")
    val tag = StorageRootManager.sha256Hex(LanSyncJson.codec.encodeToString(header))
    RandomAccessFile(staging, "rw").use { output ->
        val samePayload = prefixFile.isFile && prefixFile.length() == tag.length.toLong() && prefixFile.readText() == tag
        var offset = if (samePayload && output.length() <= header.bytes) output.length() else 0L
        if (offset != header.bytes) offset -= offset % MEDIA_CHUNK_BYTES
        output.setLength(offset)
        if (!samePayload) prefixFile.writeText(tag)
        output.seek(offset)
        channel.send(RESUME, offset)
        while (offset < header.bytes) {
            currentCoroutineContext().ensureActive()
            val expected = minOf(MEDIA_CHUNK_BYTES.toLong(), header.bytes - offset).toInt()
            val chunk = channel.read(MEDIA_CHUNK_FRAME, CHUNK_OFFSET_BYTES + expected)
            requireMedia(chunk.size == CHUNK_OFFSET_BYTES + expected && ByteBuffer.wrap(chunk).long == offset, "媒体分块长度或偏移无效")
            output.write(chunk, CHUNK_OFFSET_BYTES, expected)
            output.fd.sync()
            offset += expected
        }
    }
    if (mediaSha256(staging) != header.sha256) {
        staging.delete()
        prefixFile.delete()
        throw LanSyncException(LanSyncErrorCode.CHECKSUM_MISMATCH, "整包 SHA-256 校验失败，已丢弃接收数据")
    }
}

private fun validResumeOffset(offset: Long, bytes: Long): Boolean =
    offset in 0..bytes && (offset == bytes || offset % MEDIA_CHUNK_BYTES == 0L)

internal fun requireMedia(condition: Boolean, message: String) {
    if (!condition) throw LanSyncException(LanSyncErrorCode.VALIDATION_FAILED, message)
}

internal fun String.isSha256(): Boolean = length == 64 && all { it in '0'..'9' || it in 'a'..'f' }

internal suspend fun mediaSha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val context = currentCoroutineContext()
    file.inputStream().use { input ->
        ResponseStreams.transfer(DigestInputStream(input, digest), null, Long.MAX_VALUE, { context.ensureActive() })
    }
    return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
}
