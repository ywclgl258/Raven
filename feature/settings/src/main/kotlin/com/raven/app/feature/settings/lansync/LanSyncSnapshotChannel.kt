package com.raven.app.feature.settings.lansync

import com.raven.app.core.database.model.BackupSummary as DatabaseBackupSummary
import com.raven.app.core.model.RavenBackupPayload
import com.raven.app.core.security.BackupSummary as SecurityBackupSummary
import com.raven.app.core.security.BackupValidator
import com.raven.app.feature.settings.lansync.LanSyncFrameCodec.FRAME_DATA_SNAPSHOT
import com.raven.app.feature.settings.lansync.LanSyncFrameCodec.FRAME_SYNC_ACK
import java.io.InputStream
import java.io.OutputStream
import java.security.SecureRandom

/** Carries snapshot and acknowledgement frames once the peer and session key are authenticated. */
internal class LanSyncSnapshotChannel(
    private val input: InputStream,
    private val output: OutputStream,
    private val sessionKey: ByteArray,
    private val clientDeviceId: String,
    private val serverDeviceId: String,
    private val random: SecureRandom,
) {
    fun sendSnapshot(sequence: Int, payload: RavenBackupPayload) {
        val compressed = LanSyncEnvelopeCipher.encodeCompressedBackup(payload)
        sendEncrypted(FRAME_DATA_SNAPSHOT, sequence, compressed)
    }

    fun receiveClientSnapshot(validator: BackupValidator): RavenBackupPayload? {
        val frame = LanSyncFrameCodec.readFrame(input, LanSyncConstants.MAX_ENCRYPTED_FRAME_BYTES)
        if (frame.type != FRAME_DATA_SNAPSHOT) return null
        return decodeSnapshot(frame, sequence = 1, validator = validator).first
    }

    fun receiveServerSnapshot(
        sequence: Int,
        validator: BackupValidator,
        expectedSnapshotMessage: String,
    ): Pair<RavenBackupPayload, SecurityBackupSummary> {
        val frame = readNonErrorFrame(input, LanSyncConstants.MAX_ENCRYPTED_FRAME_BYTES)
        if (frame.type != FRAME_DATA_SNAPSHOT) {
            throw LanSyncException(LanSyncErrorCode.INVALID_PROTOCOL, expectedSnapshotMessage)
        }
        return decodeSnapshot(frame, sequence, validator)
    }

    fun sendPushAck(summary: DatabaseBackupSummary) {
        val ack = SyncAckPayload(mergedSummary = BackupSummarySnapshot.from(summary))
        val json = LanSyncJson.codec.encodeToString(ack).toByteArray(Charsets.UTF_8)
        sendEncrypted(FRAME_SYNC_ACK, sequence = 2, plaintext = json)
    }

    fun receivePushAck(): SyncAckPayload {
        val frame = readNonErrorFrame(input, LanSyncConstants.MAX_HANDSHAKE_FRAME_BYTES)
        if (frame.type != FRAME_SYNC_ACK) {
            throw LanSyncException(LanSyncErrorCode.INVALID_PROTOCOL, "对端未返回推送确认")
        }
        val plain = decrypt(frame, sequence = 2)
        return LanSyncJson.codec.decodeFromString(String(plain, Charsets.UTF_8))
    }

    fun openMediaChannel(): LanMediaChannel = LanMediaChannel(input, output, sessionKey, clientDeviceId, serverDeviceId)

    private fun sendEncrypted(frameType: Byte, sequence: Int, plaintext: ByteArray) {
        val envelope = LanSyncEnvelopeCipher.encryptJsonPayload(
            sessionKey, frameType, sequence, clientDeviceId, serverDeviceId, plaintext, random,
        )
        LanSyncFrameCodec.writeFrame(output, frameType, envelope)
    }

    private fun decodeSnapshot(
        frame: LanSyncFrameCodec.Frame,
        sequence: Int,
        validator: BackupValidator,
    ): Pair<RavenBackupPayload, SecurityBackupSummary> =
        LanSyncEnvelopeCipher.decodeCompressedBackup(decrypt(frame, sequence), validator)

    private fun decrypt(frame: LanSyncFrameCodec.Frame, sequence: Int): ByteArray =
        LanSyncEnvelopeCipher.decryptEnvelope(sessionKey, frame.type, sequence, clientDeviceId, serverDeviceId, frame.payload)
}
