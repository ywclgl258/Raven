package com.raven.app.sites.comic

import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import java.math.BigInteger
import kotlin.io.encoding.Base64
import kotlinx.serialization.json.JsonArray
import com.raven.app.core.sitespi.safePrimitiveContent

/**
 * Obfuscated HipMH image-list codec split out from [HipmhParser] to keep parsing files small.
 */

internal fun HipmhParser.swapReadingLineHost(url: String): String {
    val parsed = ComicUrl.parse(url) ?: return url
    val swapped = when (parsed.host) {
        "hip-tx-1.s3imgs.top" -> "hip-cf-1.s3imgs.top"
        "hip-cf-1.s3imgs.top" -> "hip-tx-1.s3imgs.top"
        "hip-tx-s1.s3imgs.top" -> "hip-cf-s1.s3imgs.top"
        "hip-cf-s1.s3imgs.top" -> "hip-tx-s1.s3imgs.top"
        else -> return url
    }
    return parsed.withHost(swapped).toString()
}

internal fun HipmhParser.buildApiHid(frontendHid: String): String? {
    val head = frontendHid.substringBefore('-')
    val suffix = frontendHid.substringAfter('-', "")
    val decoded = runCatching { decodeBase64Url(head) }.getOrNull() ?: return null
    val chapterPart = decoded.substringAfter('-', "")
    if (!chapterPart.startsWith("c:")) return null
    return this.encodeBase64Url(chapterPart) + if (suffix.isNotEmpty()) "-$suffix" else ""
}

internal fun HipmhParser.decodeImages(encoded: String): List<String> {
    if (!encoded.startsWith("qM9") || !encoded.endsWith("Z7") || encoded.length <= 10) {
        return emptyList()
    }
    val body = encoded.substring(3, encoded.length - 2)
    if (body.length < 6) return emptyList()
    val tailLength = (body.length - 5) / 3
    val headLength = (body.length - 5 - tailLength) / 2
    if (tailLength <= 0 || headLength <= 0) return emptyList()

    val sentinel1 = body.substring(headLength, headLength + 2)
    val sentinel2Start = body.length - 3 - tailLength
    val sentinel2 = body.substring(sentinel2Start, sentinel2Start + 3)
    val hasSentinels = sentinel1 == "Vx" && sentinel2 == "pL0"

    val head = body.take(headLength)
    val mid = body.substring(headLength + 2, sentinel2Start)
    val tail = body.takeLast(tailLength)
    val base64 = (tail + head + mid).chunked(7)
        .mapIndexed { index, block -> if (index % 2 == 1) block.reversed() else block }
        .joinToString("")
        .mapNotNull { ch ->
            val idx = ENCODED_ALPHABET.indexOf(ch)
            if (idx >= 0) DECODED_ALPHABET[idx] else null
        }
        .joinToString("")
    val decoded = runCatching { decodeBase64Url(base64) }.getOrNull() ?: return emptyList()
    val parsed = runCatching {
        (json.parseToJsonElement(decoded) as? JsonArray).orEmpty().mapNotNull { it.safePrimitiveContent() }
    }.getOrDefault(emptyList())
    if (!hasSentinels && parsed.isEmpty()) {
        throw SiteException.ParseError("嬉皮漫畫图片编码格式已变更", siteId = SiteId.HIPMH)
    }
    return parsed
}

internal fun HipmhParser.decoyIndex(size: Int, orderId: Long, sid: Long): Int? {
    if (size <= 1) return null
    val key = (sid.toBigInteger() * DECOY_SID_FACTOR)
        .xor(size.toBigInteger() * DECOY_SIZE_FACTOR)
        .mod(size.toBigInteger())
    return orderId.toBigInteger().xor(key).takeIf { it in BigInteger.ZERO..<size.toBigInteger() }?.toInt()
}

internal fun HipmhParser.encodeBase64Url(raw: String): String =
    Base64.UrlSafe.encode(raw.toByteArray(Charsets.UTF_8)).trimEnd('=')

private fun decodeBase64Url(raw: String): String {
    val normalized = raw.replace('-', '+').replace('_', '/')
    val padded = normalized.padEnd((normalized.length + 3) / 4 * 4, '=')
    val bytes = Base64.decode(padded)
    return String(bytes, Charsets.UTF_8)
}

private const val ENCODED_ALPHABET = "_-9876543210abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"
private const val DECODED_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
private val DECOY_SID_FACTOR = BigInteger.valueOf(0x9E3779B1L)
private val DECOY_SIZE_FACTOR = BigInteger.valueOf(0x85EBCA6BL)
