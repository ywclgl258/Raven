package com.raven.app.core.media.storage

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.LocalMediaMetadata
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.StringReader
import java.nio.charset.CharacterCodingException
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.parsers.ParserConfigurationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.SAXParseException
import org.xml.sax.helpers.DefaultHandler

internal object LocalMetadataReader {
    const val COMIC_INFO = "ComicInfo.xml"
    const val INFO_JSON = "info.json"
    private const val MAX_BYTES = 256 * 1024
    private val dtdPattern = Regex("""<!\s*(DOCTYPE|ENTITY)\b""", RegexOption.IGNORE_CASE)

    fun isMetadata(name: String): Boolean {
        val normalized = normalizeEntryName(name) ?: return false
        return normalized.equals(COMIC_INFO, ignoreCase = true) ||
            normalized.equals(INFO_JSON, ignoreCase = true)
    }

    fun isComicInfo(name: String): Boolean =
        normalizeEntryName(name)?.equals(COMIC_INFO, ignoreCase = true) == true

    fun read(input: InputStream, name: String): LocalMediaMetadata? {
        val normalized = normalizeEntryName(name) ?: return null
        val bytes = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (bytes.size() <= MAX_BYTES) {
            val count = input.read(buffer, 0, minOf(buffer.size, MAX_BYTES + 1 - bytes.size()))
            if (count < 0) {
                val text = decodeText(bytes.toByteArray()).removePrefix("\uFEFF")
                return if (normalized.equals(COMIC_INFO, ignoreCase = true)) xml(text) else json(text)
            }
            bytes.write(buffer, 0, count)
        }
        return null
    }

    /** Skips malformed optional metadata while leaving input errors and archive limits to the importer. */
    fun readOptional(input: InputStream, name: String): LocalMediaMetadata? = try {
        read(input, name)
    } catch (error: IllegalArgumentException) {
        invalidMetadata(error)
    } catch (error: CharacterCodingException) {
        invalidMetadata(error)
    } catch (error: SAXException) {
        invalidMetadata(error)
    } catch (error: ParserConfigurationException) {
        invalidMetadata(error)
    }

    private fun invalidMetadata(error: Exception): LocalMediaMetadata? {
        RavenLog.w("LocalMetadata", "Unable to parse optional local metadata", error)
        return null
    }

    private fun normalizeEntryName(name: String): String? {
        val cleaned = name.replace('\\', '/').trimStart('/')
        if (cleaned.isEmpty() || cleaned.endsWith('/')) return null
        val parts = cleaned.split('/')
        if (parts.any { it.isEmpty() || it == "." || it == ".." || it == "__MACOSX" }) return null
        if (parts.size > 2) return null
        return parts.last()
    }

    private fun decodeText(raw: ByteArray): String = when {
        raw.size >= 2 && raw[0] == 0xFF.toByte() && raw[1] == 0xFE.toByte() ->
            String(raw, 2, raw.size - 2, Charsets.UTF_16LE)
        raw.size >= 2 && raw[0] == 0xFE.toByte() && raw[1] == 0xFF.toByte() ->
            String(raw, 2, raw.size - 2, Charsets.UTF_16BE)
        raw.size >= 3 && raw[0] == 0xEF.toByte() && raw[1] == 0xBB.toByte() && raw[2] == 0xBF.toByte() ->
            raw.decodeToString(startIndex = 3, throwOnInvalidSequence = true)
        else -> raw.decodeToString(throwOnInvalidSequence = true)
    }

    private fun xml(text: String): LocalMediaMetadata? {
        // Reject DTD / entity declarations before touching any XML parser (covers both Xerces and AOSP Harmony).
        if (dtdPattern.containsMatchIn(text)) return null
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            isExpandEntityReferences = false
            trySetFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
            trySetFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            trySetFeature("http://xml.org/sax/features/external-general-entities", false)
            trySetFeature("http://xml.org/sax/features/external-parameter-entities", false)
        }
        val builder = factory.newDocumentBuilder().apply {
            setEntityResolver { _, _ -> InputSource(StringReader("")) }
            setErrorHandler(object : DefaultHandler() {
                override fun error(error: SAXParseException) { throw error }
                override fun fatalError(error: SAXParseException) { throw error }
            })
        }
        val root = builder.parse(InputSource(StringReader(text))).documentElement
        if (root.nodeName != "ComicInfo") return null
        val values = buildMap {
            for (index in 0 until root.childNodes.length) {
                val child = root.childNodes.item(index)
                if (child.nodeType == org.w3c.dom.Node.ELEMENT_NODE) put(child.nodeName, child.textContent)
            }
        }
        return LocalMediaMetadata(
            localId = "",
            title = clean(values["Title"]),
            author = clean(values["Writer"]) ?: clean(values["Penciller"]),
            series = clean(values["Series"]),
            language = clean(values["LanguageISO"]),
            tags = split(values["Tags"]) + split(values["Genre"]),
        )
    }

    private fun DocumentBuilderFactory.trySetFeature(feature: String, value: Boolean) {
        try {
            setFeature(feature, value)
        } catch (_: ParserConfigurationException) {
            RavenLog.d("LocalMetadata", "XML parser does not support optional feature $feature")
        }
    }

    private fun json(text: String): LocalMediaMetadata? {
        val node = Json.parseToJsonElement(text) as? JsonObject ?: return null
        fun value(key: String) = clean((node[key] as? JsonPrimitive)?.contentOrNull)
        val tags = when (val field = node["tags"]) {
            is JsonArray -> field.mapNotNull { clean((it as? JsonPrimitive)?.contentOrNull) }
            is JsonPrimitive -> split(field.contentOrNull)
            else -> emptyList()
        }
        return LocalMediaMetadata("", value("title"), value("author"), value("series"), value("language"), tags)
    }

    private fun clean(value: String?): String? = value?.trim()?.take(256)?.takeIf(String::isNotEmpty)

    private fun split(value: String?): List<String> = value.orEmpty().split(',', '，').mapNotNull(::clean)
}
