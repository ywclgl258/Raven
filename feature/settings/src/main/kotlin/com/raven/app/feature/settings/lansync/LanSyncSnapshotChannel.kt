package com.raven.app.feature.settings.lansync

import com.raven.app.core.database.model.BackupSummary as DatabaseBackupSummary
import com.raven.app.core.model.RavenBackupPayload
import com.raven.app.core.security.BackupSummary as SecurityBackupSummary
import com.raven.app.core.security.BackupValidator
import com.raven.app.feature.settings.lansync.LanSyncFrameCodec.FRAME_DATA_SNAPSHOT
import com.raven.app.feature.settings.lansync.LanSyncFrameCodec.FRAME_SYNC_ACK
import java.security.SecureRandom

/** Carries snapshot and acknowledgement frames once the peer and session key are authenticated. */
internal class LanSyncSnapshotChannel(
    private val frames: LanPeer,
    private val sessionKey: ByteArray,
    private val clientDeviceId: String,
    private val serverDeviceId: String,
    private val random: SecureRandom,
) {
    fun sendSnapshot(sequence: Int, payload: RavenBackupPayload) {
        val json = LanSyncJson.codec.encodeToString(payload).toByteArray(Charsets.UTF_8)
        try {
            if (json.size > RavenBackupPayload.MAX_PLAINTEXT_BYTES) {
                throw LanSyncException(LanSyncErrorCode.PAYLOAD_TOO_LARGE, "本机同步数据超过 16 MiB 上限")
            }
            NativeLanSync.sendSnapshot(
                frames.handle, sessionKey, clientDeviceId, serverDeviceId, sequence, json,
            ).requireValue()
        } finally {
            json.fill(0)
        }
    }

    fun receiveClientSnapshot(validator: BackupValidator): RavenBackupPayload? {
        val frame = receiveSnapshot(sequence = 1)
        if (frame.type != FRAME_DATA_SNAPSHOT) return null
        return LanSyncEnvelopeCipher.validateSnapshot(frame.payload, validator).first
    }

    fun receiveServerSnapshot(
        sequence: Int,
        validator: BackupValidator,
        expectedSnapshotMessage: String,
    ): Pair<RavenBackupPayload, SecurityBackupSummary> {
        val frame = receiveSnapshot(sequence).requireNonError()
        if (frame.type != FRAME_DATA_SNAPSHOT) {
            throw LanSyncException(LanSyncErrorCode.INVALID_PROTOCOL, expectedSnapshotMessage)
        }
        return LanSyncEnvelopeCipher.validateSnapshot(frame.payload, validator)
    }

    fun sendPushAck(summary: DatabaseBackupSummary) {
        val ack = SyncAckPayload(mergedSummary = BackupSummarySnapshot.from(summary))
        val json = LanSyncJson.codec.encodeToString(ack).toByteArray(Charsets.UTF_8)
        sendEncrypted(FRAME_SYNC_ACK, sequence = 2, plaintext = json)
    }

    fun receivePushAck(): SyncAckPayload {
        val frame = readNonErrorFrame(frames, LanSyncConstants.MAX_HANDSHAKE_FRAME_BYTES)
        if (frame.type != FRAME_SYNC_ACK) {
            throw LanSyncException(LanSyncErrorCode.INVALID_PROTOCOL, "对端未返回推送确认")
        }
        val plain = decrypt(frame, sequence = 2)
        return LanSyncJson.codec.decodeFromString(String(plain, Charsets.UTF_8))
    }

    fun openMediaChannel(): LanMediaChannel = LanMediaChannel(frames, sessionKey, clientDeviceId, serverDeviceId)

    private fun sendEncrypted(frameType: Byte, sequence: Int, plaintext: ByteArray) {
        val envelope = LanSyncEnvelopeCipher.encryptJsonPayload(
            sessionKey, frameType, sequence, clientDeviceId, serverDeviceId, plaintext, random,
        )
        frames.send(frameType, envelope)
    }

    private fun receiveSnapshot(sequence: Int): LanSyncFrameCodec.Frame =
        NativeLanSync.receiveSnapshot(
            frames.handle, sessionKey, clientDeviceId, serverDeviceId, sequence,
        ).requireValue()

    private fun decrypt(frame: LanSyncFrameCodec.Frame, sequence: Int): ByteArray =
        LanSyncEnvelopeCipher.decryptEnvelope(sessionKey, frame.type, sequence, clientDeviceId, serverDeviceId, frame.payload)
}
