package com.raven.app.feature.settings.lansync

import com.raven.app.core.database.model.BackupSummary as DatabaseBackupSummary
import com.raven.app.core.model.RavenBackupPayload
import kotlinx.serialization.Required
import kotlinx.serialization.Serializable
import java.io.IOException

enum class LanSyncMode(
    val displayLabel: String,
    val description: String,
) {
    TWO_WAY(
        displayLabel = "双向合并",
        description = "互相交换最新进度、收藏、片单与标签词典，双方合并至完整并集",
    ),
    PUSH(
        displayLabel = "推送到对方",
        description = "仅将本机数据合并到对方设备，本机保持不变",
    ),
    PULL(
        displayLabel = "拉取到本机",
        description = "从对方拉取快照并先预览摘要，确认后再合并到本机",
    ),
    MEDIA_TRANSFER(
        displayLabel = "离线媒体快传",
        description = "逐块加密传输已完成的图集与离线视频，接收端可立即离线打开",
    ),
}

@Serializable
internal enum class LanAuthMode {
    PIN_JPAKE,
    TRUSTED_ECDH,
}

enum class LanDiscoverySource(val badgeLabel: String) {
    NSD("mDNS 自动发现"),
    UDP_BROADCAST("局域网广播"),
    MANUAL("手动连接"),
}

enum class LanSyncErrorCode {
    INVALID_PROTOCOL,
    AUTH_FAILED,
    NOT_TRUSTED,
    RATE_LIMITED,
    PAIRING_CODE_EXPIRED,
    HANDSHAKE_TIMEOUT,
    PAYLOAD_TOO_LARGE,
    VALIDATION_FAILED,
    INTERNAL_ERROR,
    /** Whole-payload SHA-256 did not match after all chunks were assembled. */
    CHECKSUM_MISMATCH,
    /** Requested media item is not a completed local download. */
    MEDIA_NOT_FOUND,
}

data class DiscoveredLanPeer(
    val deviceId: String,
    val deviceName: String,
    val host: String,
    val port: Int,
    val appVersion: String,
    val fingerprint: String,
    val source: LanDiscoverySource,
    val lastSeenAtMs: Long,
    val isTrusted: Boolean = false,
    val lastSyncedAtMs: Long = 0L,
)

class LanSyncException(
    val errorCode: LanSyncErrorCode? = null,
    message: String,
    cause: Throwable? = null,
) : IOException(message, cause)

@Serializable
data class BackupSummarySnapshot(
    val watchHistoryCount: Int = 0,
    val readingHistoryCount: Int = 0,
    val favoritesCount: Int = 0,
    val shelvesCount: Int = 0,
    val shelfItemsCount: Int = 0,
    val smartShelvesCount: Int = 0,
    val pageBookmarksCount: Int = 0,
    val timeBookmarksCount: Int = 0,
    val imageFavoritesCount: Int = 0,
    val tagSubscriptionsCount: Int = 0,
    val seriesFollowsCount: Int = 0,
    val savedSearchesCount: Int = 0,
    val updateInboxCount: Int = 0,
    val blockedTermsCount: Int = 0,
    val searchHistoryCount: Int = 0,
    val customTagTranslationsCount: Int = 0,
) {
    val totalHistoryCount: Int get() = watchHistoryCount + readingHistoryCount

    fun toDatabaseSummary(exportedAtMs: Long, appVersion: String): DatabaseBackupSummary =
        DatabaseBackupSummary(
            schemaVersion = RavenBackupPayload.CURRENT_SCHEMA_VERSION,
            exportedAt = exportedAtMs,
            appVersion = appVersion,
            watchHistoryCount = watchHistoryCount,
            readingHistoryCount = readingHistoryCount,
            favoritesCount = favoritesCount,
            shelvesCount = shelvesCount,
            shelfItemsCount = shelfItemsCount,
            smartShelvesCount = smartShelvesCount,
            pageBookmarksCount = pageBookmarksCount,
            timeBookmarksCount = timeBookmarksCount,
            imageFavoritesCount = imageFavoritesCount,
            tagSubscriptionsCount = tagSubscriptionsCount,
            seriesFollowsCount = seriesFollowsCount,
            savedSearchesCount = savedSearchesCount,
            updateInboxCount = updateInboxCount,
            blockedTermsCount = blockedTermsCount,
            searchHistoryCount = searchHistoryCount,
            customTagTranslationsCount = customTagTranslationsCount,
        )

    companion object {
        fun from(summary: DatabaseBackupSummary): BackupSummarySnapshot = BackupSummarySnapshot(
            watchHistoryCount = summary.watchHistoryCount,
            readingHistoryCount = summary.readingHistoryCount,
            favoritesCount = summary.favoritesCount,
            shelvesCount = summary.shelvesCount,
            shelfItemsCount = summary.shelfItemsCount,
            smartShelvesCount = summary.smartShelvesCount,
            pageBookmarksCount = summary.pageBookmarksCount,
            timeBookmarksCount = summary.timeBookmarksCount,
            imageFavoritesCount = summary.imageFavoritesCount,
            tagSubscriptionsCount = summary.tagSubscriptionsCount,
            seriesFollowsCount = summary.seriesFollowsCount,
            savedSearchesCount = summary.savedSearchesCount,
            updateInboxCount = summary.updateInboxCount,
            blockedTermsCount = summary.blockedTermsCount,
            searchHistoryCount = summary.searchHistoryCount,
            customTagTranslationsCount = summary.customTagTranslationsCount,
        )
    }
}

@Serializable
data class LanSyncBeacon(
    val magic: String = BEACON_MAGIC,
    @Required
    val version: Int = PROTOCOL_VERSION,
    val kind: String = KIND_ANNOUNCE,
    val deviceId: String,
    val deviceName: String,
    val appVersion: String = "",
    val tcpPort: Int,
) {
    fun encode(): ByteArray =
        LanSyncJson.codec.encodeToString(serializer(), this).toByteArray(Charsets.UTF_8)

    companion object {
        const val BEACON_MAGIC: String = "RVNSYNC1"
        const val KIND_ANNOUNCE: String = "ANNOUNCE"
        const val KIND_PROBE: String = "PROBE"
        const val MAX_BEACON_BYTES: Int = 1024

        fun decode(bytes: ByteArray, length: Int): LanSyncBeacon? {
            if (length <= 0 || length > MAX_BEACON_BYTES || length > bytes.size) return null
            return runCatching {
                val raw = String(bytes, 0, length, Charsets.UTF_8)
                val beacon = LanSyncJson.codec.decodeFromString(serializer(), raw)
                if (beacon.magic != BEACON_MAGIC) return null
                if (beacon.version != PROTOCOL_VERSION) return null
                if (beacon.kind != KIND_ANNOUNCE && beacon.kind != KIND_PROBE) return null
                if (!isValidLanDeviceId(beacon.deviceId)) return null
                if (beacon.kind == KIND_ANNOUNCE && beacon.tcpPort !in 1024..65535) return null
                beacon.copy(
                    deviceName = beacon.deviceName.trim().take(32).ifBlank { "Raven 设备" },
                    appVersion = beacon.appVersion.trim().take(32),
                )
            }.getOrNull()
        }
    }
}

@Serializable
internal data class HelloPayload(
    val protocolVersion: Int,
    val clientDeviceId: String,
    val clientDeviceName: String,
    val clientAppVersion: String = "",
    val expectedServerDeviceId: String? = null,
    val syncMode: LanSyncMode,
    val authMode: LanAuthMode,
    val rememberDevice: Boolean = true,
    val clientNonceBase64: String,
    val clientExchangeBase64: String,
)

@Serializable
internal data class HelloAckPayload(
    val protocolVersion: Int,
    val serverDeviceId: String,
    val serverDeviceName: String,
    val serverAppVersion: String = "",
    val authMode: LanAuthMode,
    val serverNonceBase64: String,
    val serverExchangeBase64: String,
)

@Serializable
internal data class EncryptedSnapshotEnvelope(
    val ivBase64: String,
    val ciphertextBase64: String,
)

@Serializable
internal data class SyncAckPayload(
    val mergedSummary: BackupSummarySnapshot,
)

@Serializable
internal data class ErrorPayload(
    val code: LanSyncErrorCode,
    val message: String,
)


internal object LanSyncJson {
    val codec = kotlinx.serialization.json.Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
}
