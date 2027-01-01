package com.raven.app.feature.reader.novel

import com.raven.app.core.network.RavenHttpClient
import com.raven.app.core.network.executeExternalExchange
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.Socket
import java.net.URI
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlin.io.encoding.Base64
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import okhttp3.Request

/**
 * Built-in free Microsoft Edge Read Aloud neural TTS client using minimal RFC6455
 * WebSocket framing over TLS (with optional HTTP CONNECT proxy support).
 */
internal class EdgeTtsClient(
    private val apiClient: RavenHttpClient,
    private val proxySelector: ProxySelector? = null,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    @Volatile
    private var clockSkewSeconds: Double = 0.0
    private val random = SecureRandom()

    suspend fun synthesize(
        text: String,
        voice: String,
        rate: Float = 1.0f,
    ): NovelTtsSynthesisResult {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return NovelTtsSynthesisResult.Failure("空文本")

        var calibrated = false
        var lastReason = "Edge 语音合成失败"
        val targets = listOf(PRIMARY_HOST to PRIMARY_PATH, FALLBACK_HOST to FALLBACK_PATH)
        for (attempt in targets.indices) {
            val (host, path) = targets[attempt]
            val useFallback = attempt > 0
            try {
                val audio = synthesizeOnce(host, path, useFallback, cleaned, voice, rate)
                if (audio.size < MIN_AUDIO_BYTES) {
                    lastReason = "Edge 语音返回数据过小"
                    continue
                }
                return NovelTtsSynthesisResult.Audio(audio)
            } catch (ce: CancellationException) {
                throw ce
            } catch (error: HandshakeHttpException) {
                lastReason = "Edge 语音握手失败（HTTP ${error.code}）"
                if (error.code == 403 && !calibrated) {
                    calibrated = true
                    probeClockSkewSeconds()?.let { clockSkewSeconds = it }
                }
            } catch (error: Exception) {
                lastReason = error.message?.takeIf { it.isNotBlank() } ?: "Edge 语音连接失败"
            }
        }
        return NovelTtsSynthesisResult.Failure(lastReason)
    }

    private fun synthesizeOnce(
        host: String,
        path: String,
        useFallback: Boolean,
        text: String,
        voice: String,
        rate: Float,
    ): ByteArray {
        val connectionId = randomHex32()
        val gec = EdgeTtsDrm.generateSecMsGecV2(
            utcNowMillis = clockMs(),
            trustedClientToken = TRUSTED_CLIENT_TOKEN,
            clockSkewSeconds = clockSkewSeconds,
        )
        val authParam = if (useFallback) "Ocp-Apim-Subscription-Key" else "TrustedClientToken"
        val fullPath = "$path?$authParam=$TRUSTED_CLIENT_TOKEN&Sec-MS-GEC=$gec" +
            "&Sec-MS-GEC-Version=$SEC_MS_GEC_VERSION&ConnectionId=$connectionId"
        val wsKeyBytes = ByteArray(16).also(random::nextBytes)
        val wsKey = Base64.encode(wsKeyBytes)

        openTlsSocket(host, 443).use { socket ->
            socket.soTimeout = SOCKET_TIMEOUT_MS
            val input = BufferedInputStream(socket.getInputStream())
            val output = socket.getOutputStream()

            val handshake = buildString {
                append("GET $fullPath HTTP/1.1\r\n")
                append("Host: $host\r\n")
                append("Upgrade: websocket\r\n")
                append("Connection: Upgrade\r\n")
                append("Sec-WebSocket-Key: $wsKey\r\n")
                append("Sec-WebSocket-Version: 13\r\n")
                append("Pragma: no-cache\r\n")
                append("Cache-Control: no-cache\r\n")
                append("Origin: $EXTENSION_ORIGIN\r\n")
                append("User-Agent: $EDGE_USER_AGENT\r\n")
                append("Accept-Language: en-US,en;q=0.9\r\n")
                append("Cookie: muid=${randomHex32().uppercase(Locale.ROOT)};\r\n")
                append("\r\n")
            }
            output.write(handshake.toByteArray(Charsets.ISO_8859_1))
            output.flush()

            val statusLine = readAsciiLine(input) ?: throw IOException("Edge 语音握手无响应")
            val statusCode = statusLine.split(' ').getOrNull(1)?.toIntOrNull() ?: 0
            while (true) {
                val line = readAsciiLine(input) ?: break
                if (line.isEmpty()) break
            }
            if (statusCode != 101) {
                throw HandshakeHttpException(statusCode)
            }

            val ts = rfcTimestamp(clockMs())
            val configMessage = "X-Timestamp:$ts\r\n" +
                "Content-Type:application/json; charset=utf-8\r\n" +
                "Path:speech.config\r\n\r\n" +
                SPEECH_CONFIG_JSON + "\r\n"
            writeClientFrame(output, OPCODE_TEXT, configMessage.toByteArray(Charsets.UTF_8))

            val requestId = randomHex32()
            val ssml = buildSsml(text, voice, rate)
            val ssmlMessage = "X-RequestId:$requestId\r\n" +
                "Content-Type:application/ssml+xml\r\n" +
                "X-Timestamp:${ts}Z\r\n" +
                "Path:ssml\r\n\r\n" +
                ssml
            writeClientFrame(output, OPCODE_TEXT, ssmlMessage.toByteArray(Charsets.UTF_8))
            output.flush()

            val audioOut = ByteArrayOutputStream()
            while (true) {
                val frame = readServerFrame(input) ?: throw IOException("Edge 语音连接提前关闭")
                when (frame.opcode) {
                    OPCODE_TEXT -> {
                        val payload = String(frame.payload, Charsets.UTF_8)
                        if (payload.contains("Path:turn.end")) {
                            runCatching { writeClientFrame(output, OPCODE_CLOSE, ByteArray(0)); output.flush() }
                            return audioOut.toByteArray()
                        }
                    }
                    OPCODE_BINARY -> {
                        extractAudioChunk(frame.payload)?.let { audioOut.write(it) }
                    }
                    OPCODE_PING -> {
                        writeClientFrame(output, OPCODE_PONG, frame.payload)
                        output.flush()
                    }
                    OPCODE_CLOSE -> {
                        val bytes = audioOut.toByteArray()
                        if (bytes.size >= MIN_AUDIO_BYTES) return bytes
                        throw IOException("Edge 语音连接被服务端关闭")
                    }
                }
            }
        }
    }

    private fun openTlsSocket(host: String, port: Int): SSLSocket {
        val rawSocket = Socket()
        val proxy = runCatching {
            proxySelector?.select(URI("https://$host:$port"))
                ?.firstOrNull { it.type() == Proxy.Type.HTTP }
        }.getOrNull()
        val sslFactory = SSLSocketFactory.getDefault() as SSLSocketFactory
        val connected = if (proxy != null && proxy.address() is InetSocketAddress) {
            val proxyAddr = proxy.address() as InetSocketAddress
            rawSocket.connect(proxyAddr, CONNECT_TIMEOUT_MS)
            rawSocket.soTimeout = CONNECT_TIMEOUT_MS
            val out = rawSocket.getOutputStream()
            out.write(
                "CONNECT $host:$port HTTP/1.1\r\nHost: $host:$port\r\nProxy-Connection: Keep-Alive\r\n\r\n"
                    .toByteArray(Charsets.ISO_8859_1),
            )
            out.flush()
            val input = BufferedInputStream(rawSocket.getInputStream())
            val status = readAsciiLine(input) ?: throw IOException("代理 CONNECT 无响应")
            val code = status.split(' ').getOrNull(1)?.toIntOrNull() ?: 0
            while (true) {
                val line = readAsciiLine(input) ?: break
                if (line.isEmpty()) break
            }
            if (code !in 200..299) {
                rawSocket.close()
                throw IOException("代理 CONNECT 失败（HTTP $code）")
            }
            sslFactory.createSocket(rawSocket, host, port, true) as SSLSocket
        } else {
            rawSocket.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
            sslFactory.createSocket(rawSocket, host, port, true) as SSLSocket
        }
        runCatching {
            val params = connected.sslParameters
            params.serverNames = listOf(SNIHostName(host))
            params.endpointIdentificationAlgorithm = "HTTPS"
            connected.sslParameters = params
        }
        connected.soTimeout = SOCKET_TIMEOUT_MS
        connected.startHandshake()
        return connected
    }

    private suspend fun probeClockSkewSeconds(): Double? = runCatching {
        val request = Request.Builder()
            .url("https://$PRIMARY_HOST/")
            .head()
            .build()
        val serverDateHeader = executeExternalExchange(apiClient, request, followRedirects = false) { response ->
            response.header("Date")
        } ?: return@runCatching null
        val fmt = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("GMT")
        }
        val parsed = fmt.parse(serverDateHeader) ?: return@runCatching null
        (parsed.time - clockMs()) / 1000.0
    }.getOrNull()

    private fun writeClientFrame(output: OutputStream, opcode: Int, payload: ByteArray) {
        val mask = ByteArray(4).also(random::nextBytes)
        output.write(0x80 or (opcode and 0x0F))
        val len = payload.size
        when {
            len < 126 -> output.write(0x80 or len)
            len <= 65_535 -> {
                output.write(0x80 or 126)
                output.write((len ushr 8) and 0xFF)
                output.write(len and 0xFF)
            }
            else -> {
                output.write(0x80 or 127)
                val longLen = len.toLong()
                for (shift in 56 downTo 0 step 8) {
                    output.write(((longLen ushr shift) and 0xFFL).toInt())
                }
            }
        }
        output.write(mask)
        val masked = ByteArray(len) { i -> (payload[i].toInt() xor mask[i and 3].toInt()).toByte() }
        output.write(masked)
    }

    private fun readServerFrame(input: InputStream): WsFrame? {
        val b0 = input.read()
        if (b0 < 0) return null
        val b1 = input.read()
        if (b1 < 0) return null
        val opcode = b0 and 0x0F
        val masked = (b1 and 0x80) != 0
        var length = (b1 and 0x7F).toLong()
        if (length == 126L) {
            val hi = input.read()
            val lo = input.read()
            if (hi < 0 || lo < 0) throw EOFException()
            length = ((hi shl 8) or lo).toLong()
        } else if (length == 127L) {
            var acc = 0L
            repeat(8) {
                val next = input.read()
                if (next < 0) throw EOFException()
                acc = (acc shl 8) or next.toLong()
            }
            length = acc
        }
        if (length < 0L || length > MAX_FRAME_BYTES) {
            throw IOException("Edge 语音帧超出上限：$length")
        }
        val mask = if (masked) readFully(input, 4) else null
        val payload = readFully(input, length.toInt())
        if (mask != null) {
            for (i in payload.indices) {
                payload[i] = (payload[i].toInt() xor mask[i and 3].toInt()).toByte()
            }
        }
        return WsFrame(opcode, payload)
    }

    private fun readFully(input: InputStream, size: Int): ByteArray {
        val buf = ByteArray(size)
        var offset = 0
        while (offset < size) {
            val read = input.read(buf, offset, size - offset)
            if (read < 0) throw EOFException()
            offset += read
        }
        return buf
    }

    private fun readAsciiLine(input: InputStream): String? {
        val out = ByteArrayOutputStream()
        var sawAny = false
        while (true) {
            val b = input.read()
            if (b < 0) return if (sawAny) out.toString("ISO-8859-1") else null
            sawAny = true
            if (b == '\n'.code) break
            if (b != '\r'.code) out.write(b)
        }
        return out.toString("ISO-8859-1")
    }

    private fun randomHex32(): String = buildString(32) {
        val hex = "0123456789abcdef"
        val bytes = ByteArray(16).also(random::nextBytes)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            append(hex[v ushr 4])
            append(hex[v and 0x0F])
        }
    }

    private fun rfcTimestamp(utcMillis: Long): String {
        val fmt = SimpleDateFormat("EEE MMM dd yyyy HH:mm:ss 'GMT+0000 (Coordinated Universal Time)'", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone("UTC")
        return fmt.format(Date(utcMillis))
    }

    private class WsFrame(val opcode: Int, val payload: ByteArray)
    private class HandshakeHttpException(val code: Int) : IOException("HTTP $code")

    companion object {
        const val TRUSTED_CLIENT_TOKEN: String = "6A5AA1D4EAFF4E9FB37E23D68491D6F4"
        const val CHROMIUM_VERSION: String = "143.0.3650.75"
        const val SEC_MS_GEC_VERSION: String = "2-$CHROMIUM_VERSION"
        const val PRIMARY_HOST: String = "speech.platform.bing.com"
        const val PRIMARY_PATH: String = "/consumer/speech/synthesize/readaloud/edge/v1"
        const val FALLBACK_HOST: String = "api.msedgeservices.com"
        const val FALLBACK_PATH: String = "/tts/cognitiveservices/websocket/v1"
        private const val EXTENSION_ORIGIN: String = "chrome-extension://jdiccldimpdaibmpdkjnbmckianbfold"
        private const val EDGE_USER_AGENT: String =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/$CHROMIUM_VERSION Safari/537.36 Edg/$CHROMIUM_VERSION"
        private const val SPEECH_CONFIG_JSON: String =
            """{"context":{"synthesis":{"audio":{"metadataoptions":{"sentenceBoundaryEnabled":"false","wordBoundaryEnabled":"false"},"outputFormat":"audio-24khz-48kbitrate-mono-mp3"}}}}"""
        private const val CONNECT_TIMEOUT_MS: Int = 8_000
        private const val SOCKET_TIMEOUT_MS: Int = 10_000
        private const val MIN_AUDIO_BYTES: Int = 256
        private const val MAX_FRAME_BYTES: Long = 4L * 1024L * 1024L
        private const val OPCODE_TEXT: Int = 0x1
        private const val OPCODE_BINARY: Int = 0x2
        private const val OPCODE_CLOSE: Int = 0x8
        private const val OPCODE_PING: Int = 0x9
        private const val OPCODE_PONG: Int = 0xA

        internal fun formatRate(rate: Float): String {
            val clamped = rate.coerceIn(0.5f, 2.0f)
            val percent = ((clamped - 1.0f) * 100f).roundToInt()
            return if (percent >= 0) "+$percent%" else "$percent%"
        }

        internal fun escapeXml(text: String): String = buildString(text.length + 8) {
            for (ch in text) {
                when (ch) {
                    '&' -> append("&amp;")
                    '<' -> append("&lt;")
                    '>' -> append("&gt;")
                    '"' -> append("&quot;")
                    '\'' -> append("&apos;")
                    else -> append(ch)
                }
            }
        }

        internal fun buildSsml(text: String, voice: String, rate: Float = 1.0f): String {
            val safeVoice = voice.trim().ifBlank { "zh-CN-XiaoxiaoNeural" }
            val rateStr = formatRate(rate)
            val escaped = escapeXml(text)
            return "<speak version='1.0' xmlns='http://www.w3.org/2001/10/synthesis' xml:lang='zh-CN'>" +
                "<voice name='$safeVoice'>" +
                "<prosody pitch='+0Hz' rate='$rateStr' volume='+0%'>$escaped</prosody>" +
                "</voice></speak>"
        }

        internal fun extractAudioChunk(frame: ByteArray): ByteArray? {
            if (frame.size < 2) return null
            val headerLen = ((frame[0].toInt() and 0xFF) shl 8) or (frame[1].toInt() and 0xFF)
            val bodyOffset = 2 + headerLen
            if (bodyOffset > frame.size) return null
            val header = String(frame, 2, headerLen, Charsets.US_ASCII)
            val isAudioPath = header.lineSequence().any { it.trim().equals("Path:audio", ignoreCase = true) }
            if (!isAudioPath) return null
            return frame.copyOfRange(bodyOffset, frame.size)
        }
    }
}
