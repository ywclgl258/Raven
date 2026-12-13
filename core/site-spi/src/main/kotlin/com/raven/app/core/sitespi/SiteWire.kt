package com.raven.app.core.sitespi

import java.io.DataInputStream
import java.io.DataOutputStream
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Only an opaque session reference travels to the parser, never the saved token. */
@Serializable
class WorkerSession(val tokenHandle: String? = null)

@Serializable
class SiteLoginResult(
    val username: String? = null,
    val bearerToken: String? = null,
    val cookies: Map<String, String> = emptyMap(),
    val secrets: Map<String, String> = emptyMap(),
)

/** Protocol v2. Keep binary bodies out of the JSON envelope and cap both sides of every frame. */
class SiteWire(private val input: DataInputStream, private val output: DataOutputStream) {
    fun readBytes(limit: Int): ByteArray {
        val size = input.readInt()
        require(size in 1..limit)
        return ByteArray(size).also(input::readFully)
    }

    fun writeBytes(bytes: ByteArray, limit: Int) {
        require(bytes.size in 1..limit)
        output.writeInt(bytes.size)
        output.write(bytes)
    }

    private inline fun <reified T> write(value: T, limit: Int = MAX_META) =
        writeBytes(Json.encodeToString(value).encodeToByteArray(), limit)

    private inline fun <reified T> read(limit: Int = MAX_META): T =
        Json.decodeFromString(readBytes(limit).decodeToString(throwOnInvalidSequence = true))

    fun start(operation: String, payload: String, session: WorkerSession) {
        output.writeUTF(operation)
        write(payload, MAX_RESULT)
        write(session)
        output.flush()
    }

    fun payload(): String = read(MAX_RESULT)
    fun session(): WorkerSession = read()

    fun execute(request: SiteHttpRequest): SiteHttpResponse {
        output.writeUTF("http")
        write(request.copy(body = null))
        val body = request.body
        output.writeBoolean(body != null)
        if (body != null) writeBytes(body, MAX_POST)
        output.flush()
        val reply = read<SiteHttpResponse>()
        return if (input.readBoolean()) reply.copy(body = readBytes(MAX_BODY)) else reply
    }

    fun request(): SiteHttpRequest {
        val request = read<SiteHttpRequest>()
        require(request.body == null)
        return if (input.readBoolean()) request.copy(body = readBytes(MAX_POST)) else request
    }

    fun respond(response: SiteHttpResponse) {
        write(response.copy(body = byteArrayOf()))
        output.writeBoolean(response.body.isNotEmpty())
        if (response.body.isNotEmpty()) writeBytes(response.body, MAX_BODY)
        output.flush()
    }

    companion object {
        const val MAX_WORKER = 8 * 1024 * 1024
        const val MAX_SITE = 1024 * 1024
        const val MAX_BODY = 4 * 1024 * 1024
        const val MAX_RESULT = 2 * 1024 * 1024
        const val MAX_POST = 128 * 1024
        private const val MAX_META = 64 * 1024
    }
}
