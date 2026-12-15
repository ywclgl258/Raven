package com.raven.app.core.sitespi

import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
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

/**
 * Framing of the worker→host outcome. `"result"`/`"failed"`/`"auth"` are the original protocol;
 * `"truncated"` exists because only a series-catalogue check can legitimately mean "the site
 * admitted an incomplete catalogue". Every other operation keeps the old failure meaning, so no
 * caller loses its own fallback just because a parser happened to report a short list.
 */
object SiteWireOutcome {
    const val RESULT: String = "result"
    const val FAILED: String = "failed"
    const val AUTH: String = "auth"
    const val TRUNCATED: String = "truncated"
    private const val RATE_LIMITED = "rate-limited"

    /** The only operation whose failure may carry the "catalogue incomplete" meaning. */
    const val SERIES_OPERATION: String = "series"

    /** Frame kind the worker writes for [error] on [operation]. Never inspects messages. */
    fun kindOf(error: SiteException, operation: String): String = when (error) {
        is SiteException.TruncatedCatalog -> if (operation == SERIES_OPERATION) TRUNCATED else FAILED
        is SiteException.AuthRequired -> AUTH
        is SiteException.RateLimited -> if (operation == WorkDeclaration.INTERACT) RATE_LIMITED else FAILED
        else -> FAILED
    }

    /**
     * The typed error a host frame stands for, or null when it must be treated as a plain failure:
     * a `truncated` frame outside a series check is not proof of anything about a catalogue.
     */
    fun errorFor(kind: String, siteId: SiteId?, operation: String): SiteException? = when {
        kind == RATE_LIMITED && operation == WorkDeclaration.INTERACT -> SiteException.RateLimited(siteId = siteId)
        kind == AUTH -> SiteException.AuthRequired("请检查登录信息", siteId)
        kind == TRUNCATED && operation == SERIES_OPERATION ->
            SiteException.TruncatedCatalog("章节目录未能完整加载", siteId)
        else -> null
    }

    /** True when the frame means the check failed, so the host may apply its own failure policy. */
    fun isFailure(kind: String, operation: String): Boolean =
        kind == FAILED || (kind == TRUNCATED && operation != SERIES_OPERATION)
}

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
        val hasBody = input.readBoolean()
        if (reply.code == 0) throw SiteException.Network("站点请求失败", siteId = request.siteId)
        return if (hasBody) reply.copy(body = readBytes(bodyLimit(request))) else reply
    }

    fun request(): SiteHttpRequest {
        val request = read<SiteHttpRequest>()
        require(request.body == null)
        return if (input.readBoolean()) request.copy(body = readBytes(MAX_POST)) else request
    }

    // Only the host-authorized request can raise the outgoing limit. The worker caps its own read too.
    private fun bodyLimit(request: SiteHttpRequest?): Int =
        if (request?.maxResponseBytes == PublicVideoIndex.MAX_BYTES.toLong()) PublicVideoIndex.MAX_BYTES else MAX_BODY

    fun respond(response: SiteHttpResponse, authorized: SiteHttpRequest? = null) {
        write(response.copy(body = byteArrayOf()))
        output.writeBoolean(response.body.isNotEmpty())
        if (response.body.isNotEmpty()) writeBytes(response.body, bodyLimit(authorized))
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
