package com.raven.app.feature.settings.lansync

import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.SiteId
import java.io.File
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
internal const val MAX_MEDIA_BYTES = 64L * 1024 * 1024 * 1024
internal const val MAX_MEDIA_OFFERS = 4096
private const val CATALOG: Byte = 8
private const val SELECTION: Byte = 9
private const val BEGIN: Byte = 10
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
    val header = channel.describe(offer, file)
    currentCoroutineContext().ensureActive()
    channel.send(BEGIN, header)
    channel.sendFile(file, header.bytes)
    currentCoroutineContext().ensureActive()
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
    requireMedia(
        StorageRootManager.directChild(parent, staging) && StorageRootManager.directChild(parent, prefixFile),
        "媒体暂存目录无效",
    )
    currentCoroutineContext().ensureActive()
    channel.receiveFile(staging, header)
    currentCoroutineContext().ensureActive()
}

internal fun requireMedia(condition: Boolean, message: String) {
    if (!condition) throw LanSyncException(LanSyncErrorCode.VALIDATION_FAILED, message)
}

internal fun String.isSha256(): Boolean = length == 64 && all { it in '0'..'9' || it in 'a'..'f' }
