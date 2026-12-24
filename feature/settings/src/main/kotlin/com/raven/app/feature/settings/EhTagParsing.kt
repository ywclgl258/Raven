package com.raven.app.feature.settings

import com.raven.app.core.common.ChineseScriptNormalizer
import com.raven.app.core.common.ResponseStreams
import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.model.TagTranslationEntry
import com.raven.app.core.model.TagTranslationSource
import java.io.ByteArrayInputStream
import java.nio.charset.CharacterCodingException
import java.util.Locale
import java.util.zip.GZIPInputStream
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
internal data class EhTagDatabaseDto(
    val version: Int = 0,
    val data: List<EhTagNamespaceBlockDto> = emptyList(),
)

@Serializable
internal data class EhTagNamespaceBlockDto(
    val namespace: String = "",
    val data: Map<String, EhTagItemDto> = emptyMap(),
)

@Serializable
internal data class EhTagItemDto(
    val name: String = "",
    val intro: String = "",
)

internal const val ASSET_GZIP_NAME: String = "db.text.json.gz"
internal const val ASSET_PLAIN_NAME: String = "db.text.json"
internal const val MAX_DOWNLOAD_BYTES: Int = 24 * 1024 * 1024
private const val MAX_DECOMPRESSED_BYTES: Int = 48 * 1024 * 1024
private const val MAX_INTRO_CHARS: Int = 240

private val MARKDOWN_IMAGE_REGEX = Regex("!\\[[^\\]]*\\]\\([^)]*\\)")
private val MARKDOWN_LINK_REGEX = Regex("\\[([^\\]]+)\\]\\([^)]*\\)")
private val HTML_TAG_REGEX = Regex("<[^>]+>")
private val MULTI_SPACE_REGEX = Regex("\\s+")
private val UNICODE_SPACE = MULTI_SPACE_REGEX.matches("\u3000")

internal fun selectDatabaseAsset(assets: List<GitHubReleaseAssetDto>): GitHubReleaseAssetDto? {
    if (assets.isEmpty()) return null
    assets.firstOrNull { it.name.trim().equals(ASSET_GZIP_NAME, ignoreCase = true) }?.let { return it }
    return assets.firstOrNull { it.name.trim().equals(ASSET_PLAIN_NAME, ignoreCase = true) }
}

internal fun decodePayloadText(assetName: String, rawBytes: ByteArray): String {
    val isGzip = assetName.trim().lowercase(Locale.ROOT).endsWith(".gz") ||
        (rawBytes.size >= 2 && rawBytes[0] == 0x1f.toByte() && rawBytes[1] == 0x8b.toByte())
    if (!isGzip) {
        return rawBytes.toString(Charsets.UTF_8)
    }
    return GZIPInputStream(ByteArrayInputStream(rawBytes)).use { gzip ->
        ResponseStreams.readBounded(gzip, MAX_DECOMPRESSED_BYTES, "解压后的词库体积超出安全上限") {}
    }.toString(Charsets.UTF_8)
}

internal fun cleanMarkdownText(raw: String): String {
    if (raw.isBlank()) return ""
    return raw
        .replace(MARKDOWN_IMAGE_REGEX, "")
        .replace(MARKDOWN_LINK_REGEX, "$1")
        .replace(HTML_TAG_REGEX, "")
        .replace(MULTI_SPACE_REGEX, " ")
        .trim()
}

private const val BATCH_BYTES = 1_800_000
private const val HEADER_BYTES = 2 * Int.SIZE_BYTES

private fun String.dictionaryBytes(): ByteArray = try {
    encodeToByteArray(throwOnInvalidSequence = true)
} catch (_: CharacterCodingException) {
    val chars = toCharArray()
    for (i in indices) {
        val lone = when {
            this[i].isHighSurrogate() -> getOrNull(i + 1)?.isLowSurrogate() != true
            this[i].isLowSurrogate() -> getOrNull(i - 1)?.isHighSurrogate() != true
            else -> false
        }
        if (lone) chars[i] = '\uFFFD'
    }
    chars.concatToString().encodeToByteArray()
}

internal fun parseEhTagJson(
    jsonText: String,
    updatedAt: Long,
    json: Json = Json { ignoreUnknownKeys = true },
): List<TagTranslationEntry> {
    val parsed = json.decodeFromString(EhTagDatabaseDto.serializer(), jsonText)
    val result = ArrayList<TagTranslationEntry>(4_096)
    for (block in parsed.data) {
        val ns = TagDictionary.normalizeNamespace(block.namespace)
        if (ns == "rows") continue
        fun entry(slug: String, name: String, intro: String) =
            TagTranslationEntry(
                namespace = ns,
                rawSlug = slug,
                chineseName = name,
                intro = intro.take(MAX_INTRO_CHARS),
                source = TagTranslationSource.COMMUNITY_EHTAG,
                updatedAt = updatedAt,
            )
        val fields = ArrayList<ByteArray>()
        var packetBytes = HEADER_BYTES
        fun flush() {
            if (fields.isEmpty()) return
            val cleaned = checkNotNull(RustParsers.request(73, {
                flag(UNICODE_SPACE)
                int(fields.size / 3)
                fields.forEach { bytes(it) }
            }) {
                buildList<TagTranslationEntry> {
                    while (hasRemaining()) add(entry(text(), text(), text()))
                }
            }) { "Rust op 73 unavailable" }
            result.addAll(cleaned)
            fields.clear()
            packetBytes = HEADER_BYTES
        }

        for ((slug, item) in block.data) {
            val key = ChineseScriptNormalizer.toSimplified(slug).dictionaryBytes()
            val name = item.name.dictionaryBytes()
            // Strip Markdown before truncation in Rust. A leading image can hide the entire intro.
            val intro = item.intro.dictionaryBytes()
            val rowBytes = 3 * Int.SIZE_BYTES + key.size + name.size + intro.size
            if (packetBytes + rowBytes > BATCH_BYTES || fields.size == 3 * 256) flush()
            // A single row may use the remaining headroom up to the bridge's hard limit.
            require(HEADER_BYTES + rowBytes <= 2 * 1024 * 1024) { "EhTag 词条超出解析上限" }
            fields.add(key)
            fields.add(name)
            fields.add(intro)
            packetBytes += rowBytes
        }
        flush()
    }
    return result
}
