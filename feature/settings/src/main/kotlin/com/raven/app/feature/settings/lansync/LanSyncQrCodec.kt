package com.raven.app.feature.settings.lansync

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.raven.app.core.security.LanSyncCrypto
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.EnumMap

/**
 * Ephemeral, credential-free LAN pairing payload encoded inside a QR code.
 *
 * Security invariant: ONLY carries private LAN IPv4, TCP port, 6-digit one-time pairing PIN,
 * and device public fingerprint. Never carries site cookies, tokens, master PINs, or backup keys.
 */
data class LanSyncQrPayload(
    val host: String,
    val port: Int,
    val pin: String,
    val fingerprint: String,
)

/** Square monochrome QR matrix (`size * size`, `true` = dark module). */
data class LanSyncQrMatrix(
    val size: Int,
    val modules: BooleanArray,
) {
    fun isDark(x: Int, y: Int): Boolean =
        x in 0 until size && y in 0 until size && modules[y * size + x]

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is LanSyncQrMatrix) return false
        return size == other.size && modules.contentEquals(other.modules)
    }

    override fun hashCode(): Int = 31 * size + modules.contentHashCode()
}

object LanSyncQrCodec {
    const val SCHEME: String = "raven-lan"
    const val VERSION_HOST: String = "v1"
    private const val PREFIX: String = "$SCHEME://$VERSION_HOST?"
    private const val MAX_URI_LENGTH: Int = 512

    private val ALLOWED_QUERY_KEYS = setOf("host", "port", "pin", "fp")
    private val FINGERPRINT_REGEX = Regex("^[A-Za-z0-9:_-]{4,64}$")

    fun encode(
        payload: LanSyncQrPayload,
        allowLoopback: Boolean = false,
    ): String {
        val host = payload.host.trim()
        require(LanSyncAddressValidator.isAllowedLanIpv4(host, allowLoopback = allowLoopback)) {
            "仅支持局域网私有 IPv4 地址生成配对二维码"
        }
        require(payload.port in 1024..65535) { "局域网同步端口超出合法范围" }
        val pin = payload.pin.trim()
        require(pin.length == LanSyncCrypto.PIN_LENGTH && pin.all(Char::isDigit)) {
            "一次性配对码必须为 ${LanSyncCrypto.PIN_LENGTH} 位数字"
        }
        val fp = payload.fingerprint.trim()
        require(FINGERPRINT_REGEX.matches(fp)) { "设备指纹格式无效" }

        return buildString {
            append(PREFIX)
            append("host=").append(urlEncode(host))
            append("&port=").append(payload.port)
            append("&pin=").append(pin)
            append("&fp=").append(urlEncode(fp))
        }
    }

    fun decode(
        rawUri: String,
        allowLoopback: Boolean = false,
    ): LanSyncQrPayload? {
        val trimmed = rawUri.trim()
        if (trimmed.isEmpty() || trimmed.length > MAX_URI_LENGTH) return null
        if (!trimmed.startsWith(PREFIX, ignoreCase = false)) return null
        val query = trimmed.removePrefix(PREFIX)
        if (query.isEmpty() || query.contains('#')) return null

        val params = LinkedHashMap<String, String>()
        for (pair in query.split('&')) {
            val eq = pair.indexOf('=')
            if (eq <= 0 || eq == pair.lastIndex) return null
            val key = pair.substring(0, eq)
            if (key !in ALLOWED_QUERY_KEYS) return null
            if (key in params) return null
            val value = runCatching { URLDecoder.decode(pair.substring(eq + 1), "UTF-8") }.getOrNull()
                ?: return null
            params[key] = value.trim()
        }
        if (params.size != ALLOWED_QUERY_KEYS.size) return null

        val host = params["host"] ?: return null
        if (!LanSyncAddressValidator.isAllowedLanIpv4(host, allowLoopback = allowLoopback)) return null
        val port = params["port"]?.toIntOrNull() ?: return null
        if (port !in 1024..65535) return null
        val pin = params["pin"] ?: return null
        if (pin.length != LanSyncCrypto.PIN_LENGTH || !pin.all(Char::isDigit)) return null
        val fp = params["fp"] ?: return null
        if (!FINGERPRINT_REGEX.matches(fp)) return null

        return LanSyncQrPayload(
            host = host,
            port = port,
            pin = pin,
            fingerprint = fp,
        )
    }

    fun encodeToMatrix(
        uri: String,
        preferredSize: Int = 256,
    ): LanSyncQrMatrix? = runCatching {
        if (uri.isBlank() || uri.length > MAX_URI_LENGTH) return null
        val hints = EnumMap<EncodeHintType, Any>(EncodeHintType::class.java).apply {
            put(EncodeHintType.CHARACTER_SET, "UTF-8")
            put(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M)
            put(EncodeHintType.MARGIN, 1)
        }
        val bitMatrix = QRCodeWriter().encode(
            uri,
            BarcodeFormat.QR_CODE,
            preferredSize.coerceIn(64, 1024),
            preferredSize.coerceIn(64, 1024),
            hints,
        )
        val size = bitMatrix.width
        if (size <= 0 || size != bitMatrix.height) return null
        val modules = BooleanArray(size * size)
        for (y in 0 until size) {
            val rowOffset = y * size
            for (x in 0 until size) {
                modules[rowOffset + x] = bitMatrix[x, y]
            }
        }
        LanSyncQrMatrix(size = size, modules = modules)
    }.getOrNull()

    fun decodeFromArgbPixels(
        pixels: IntArray,
        width: Int,
        height: Int,
    ): String? = runCatching {
        if (width <= 0 || height <= 0 || pixels.size < width * height) return null
        val source = RGBLuminanceSource(width, height, pixels)
        val bitmap = BinaryBitmap(HybridBinarizer(source))
        val hints = EnumMap<DecodeHintType, Any>(DecodeHintType::class.java).apply {
            put(DecodeHintType.POSSIBLE_FORMATS, listOf(BarcodeFormat.QR_CODE))
            put(DecodeHintType.TRY_HARDER, true)
            put(DecodeHintType.CHARACTER_SET, "UTF-8")
        }
        MultiFormatReader().decode(bitmap, hints).text
    }.getOrNull()

    private fun urlEncode(value: String): String = URLEncoder.encode(value, "UTF-8")
}
