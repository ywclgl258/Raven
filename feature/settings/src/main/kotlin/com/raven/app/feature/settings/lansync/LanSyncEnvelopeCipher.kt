package com.raven.app.feature.settings.lansync

import com.raven.app.core.model.RavenBackupPayload
import com.raven.app.core.security.BackupSummary as SecurityBackupSummary
import com.raven.app.core.security.BackupValidator
import com.raven.app.core.security.LanSyncCrypto
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.SecureRandom

internal object LanSyncEnvelopeCipher {
    fun buildAad(
        frameType: Byte,
        sequence: Int,
        clientDeviceId: String,
        serverDeviceId: String,
    ): ByteArray = buildString {
        append(LanSyncConstants.PROTOCOL_VERSION)
        append('|')
        append(frameType.toInt())
        append('|')
        append(sequence)
        append('|')
        append(clientDeviceId)
        append('|')
        append(serverDeviceId)
    }.toByteArray(Charsets.UTF_8)

    fun encryptJsonPayload(
        sessionKey: ByteArray,
        frameType: Byte,
        sequence: Int,
        clientDeviceId: String,
        serverDeviceId: String,
        plaintext: ByteArray,
        random: SecureRandom,
    ): ByteArray {
        val iv = LanSyncCrypto.randomBytes(LanSyncCrypto.IV_BYTES, random)
        val aad = buildAad(frameType, sequence, clientDeviceId, serverDeviceId)
        val ciphertext = LanSyncCrypto.encryptFrame(
            sessionKey = sessionKey,
            iv = iv,
            aad = aad,
            plaintext = plaintext,
        )
        val envelope = EncryptedSnapshotEnvelope(
            ivBase64 = LanSyncCrypto.encodeBase64(iv),
            ciphertextBase64 = LanSyncCrypto.encodeBase64(ciphertext),
        )
        return LanSyncJson.codec.encodeToString(envelope).toByteArray(Charsets.UTF_8)
    }

    fun decryptEnvelope(
        sessionKey: ByteArray,
        frameType: Byte,
        sequence: Int,
        clientDeviceId: String,
        serverDeviceId: String,
        rawEnvelopeBytes: ByteArray,
    ): ByteArray {
        val envelope = try {
            LanSyncJson.codec.decodeFromString<EncryptedSnapshotEnvelope>(
                String(rawEnvelopeBytes, Charsets.UTF_8),
            )
        } catch (e: Exception) {
            throw LanSyncException(LanSyncErrorCode.INVALID_PROTOCOL, "无法解析加密数据信封", e)
        }
        val iv = try {
            LanSyncCrypto.decodeBase64(envelope.ivBase64)
        } catch (e: IllegalArgumentException) {
            throw LanSyncException(LanSyncErrorCode.INVALID_PROTOCOL, "加密 IV 格式无效", e)
        }
        val ciphertext = try {
            LanSyncCrypto.decodeBase64(envelope.ciphertextBase64)
        } catch (e: IllegalArgumentException) {
            throw LanSyncException(LanSyncErrorCode.INVALID_PROTOCOL, "加密密文格式无效", e)
        }
        val aad = buildAad(frameType, sequence, clientDeviceId, serverDeviceId)
        return try {
            LanSyncCrypto.decryptFrame(
                sessionKey = sessionKey,
                iv = iv,
                aad = aad,
                ciphertext = ciphertext,
            )
        } catch (e: GeneralSecurityException) {
            throw LanSyncException(LanSyncErrorCode.AUTH_FAILED, "同步数据密文认证失败", e)
        }
    }

    fun encodeCompressedBackup(payload: RavenBackupPayload): ByteArray {
        val jsonBytes = LanSyncJson.codec.encodeToString(payload).toByteArray(Charsets.UTF_8)
        return try {
            if (jsonBytes.size > RavenBackupPayload.MAX_PLAINTEXT_BYTES) {
                throw LanSyncException(
                    errorCode = LanSyncErrorCode.PAYLOAD_TOO_LARGE,
                    message = "本机同步数据超过 16 MiB 上限",
                )
            }
            LanSyncCrypto.gzipCompress(jsonBytes)
        } finally {
            jsonBytes.fill(0)
        }
    }

    fun decodeCompressedBackup(
        compressed: ByteArray,
        validator: BackupValidator,
    ): Pair<RavenBackupPayload, SecurityBackupSummary> {
        val plain = try {
            LanSyncCrypto.gzipDecompressBounded(compressed, RavenBackupPayload.MAX_PLAINTEXT_BYTES)
        } catch (e: IOException) {
            throw LanSyncException(
                errorCode = LanSyncErrorCode.PAYLOAD_TOO_LARGE,
                message = e.message ?: "解压同步快照失败",
                cause = e,
            )
        }
        return try {
            val payload = try {
                LanSyncJson.codec.decodeFromString<RavenBackupPayload>(String(plain, Charsets.UTF_8))
            } catch (e: SerializationException) {
                throw LanSyncException(
                    errorCode = LanSyncErrorCode.VALIDATION_FAILED,
                    message = "对端快照 JSON 格式无效",
                    cause = e,
                )
            }
            val summary = try {
                validator.validate(payload)
            } catch (e: Exception) {
                throw LanSyncException(
                    errorCode = LanSyncErrorCode.VALIDATION_FAILED,
                    message = e.message ?: "对端快照校验未通过",
                    cause = e,
                )
            }
            payload to summary
        } finally {
            plain.fill(0)
        }
    }
}
