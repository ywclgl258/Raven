package com.raven.app.core.media.novel

import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.StringReader
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.xml.sax.InputSource

/**
 * Minimal EPUB 2/3 reader: `container.xml` → OPF (`metadata` + `manifest` + `spine`) → XHTML text.
 *
 * Everything is read from memory with hard caps on entry count and decompressed bytes so a
 * malicious archive cannot exhaust memory. Chapter hrefs are resolved against the OPF folder and
 * only entries that exist inside the archive are read — nothing is extracted to the filesystem,
 * so zip-slip is structurally impossible.
 *
 * XML is parsed with the JDK/Android built-in DOM parser (no third-party dependency); DOCTYPE is
 * rejected and external entities are disabled to rule out XXE.
 */
class EpubNovelParser {

    fun parse(input: InputStream): NovelImportBook {
        val entries = readEntries(input)
        val container = entries["META-INF/container.xml"] ?: error("EPUB 缺少 META-INF/container.xml")
        val opfPath = parseOpfPath(container) ?: error("EPUB 未声明 OPF 包文件")
        val opfBytes = entries[opfPath] ?: error("EPUB 缺少 OPF 包文件：$opfPath")
        val opf = parseOpf(opfBytes, opfPath)
        val chapters = buildChapters(opf, entries)
        val cover = opf.coverHref?.let { entries[it] }
        return NovelImportBook(
            title = opf.title.ifBlank { "未命名书籍" }.take(NovelImportLimits.MAX_TITLE_LENGTH),
            author = opf.author,
            coverBytes = cover,
            coverExtension = opf.coverHref?.substringAfterLast('.', "").orEmpty(),
            chapters = chapters,
        )
    }

    private fun readEntries(input: InputStream): Map<String, ByteArray> {
        val entries = LinkedHashMap<String, ByteArray>()
        var total = 0L
        ZipInputStream(input.buffered()).use { zip ->
            var count = 0
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory) continue
                count += 1
                check(count <= NovelImportLimits.MAX_ENTRIES) { "EPUB 条目数超过 ${NovelImportLimits.MAX_ENTRIES} 上限" }
                val name = normalize(entry.name) ?: continue
                val bytes = zip.readCapped(entry) ?: continue
                total += bytes.size
                check(total <= NovelImportLimits.MAX_TOTAL_BYTES) { "EPUB 解压体积超过上限" }
                entries[name] = bytes
            }
        }
        return entries
    }

    private fun ZipInputStream.readCapped(entry: ZipEntry): ByteArray? {
        val declared = entry.size
        if (declared > NovelImportLimits.MAX_ENTRY_BYTES) return null
        val out = java.io.ByteArrayOutputStream(if (declared in 1..Int.MAX_VALUE.toLong()) declared.toInt() else 8 * 1024)
        val buffer = ByteArray(16 * 1024)
        var written = 0L
        while (true) {
            val read = read(buffer)
            if (read < 0) break
            written += read
            if (written > NovelImportLimits.MAX_ENTRY_BYTES) return null
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    /** Normalizes an archive entry name; returns `null` for absolute or traversal paths. */
    private fun normalize(raw: String): String? {
        val cleaned = raw.replace('\\', '/').trimStart('/')
        if (cleaned.isEmpty()) return null
        val segments = cleaned.split('/')
        if (segments.any { it == ".." || it.isEmpty() }) return null
        return cleaned
    }

    private fun parseOpfPath(bytes: ByteArray): String? {
        val document = parseXml(bytes)
        return document.localElements("rootfile").firstNotNullOfOrNull { element ->
            element.getAttribute("full-path").takeIf(String::isNotBlank)?.let(::normalize)
        }
    }

    private fun parseOpf(bytes: ByteArray, opfPath: String): OpfDocument {
        val baseDir = opfPath.substringBeforeLast('/', "")
        val document = parseXml(bytes)
        val manifest = LinkedHashMap<String, String>()
        var coverId: String? = null
        document.localElements("item").forEach { item ->
            val id = item.getAttribute("id").takeIf(String::isNotBlank) ?: return@forEach
            val href = item.getAttribute("href").takeIf(String::isNotBlank) ?: return@forEach
            manifest[id] = resolveHref(baseDir, href)
            if (item.getAttribute("properties").contains("cover-image", ignoreCase = true)) coverId = id
        }
        document.localElements("meta")
            .firstOrNull { it.getAttribute("name").equals("cover", ignoreCase = true) }
            ?.let { coverId = it.getAttribute("content").takeIf(String::isNotBlank) ?: coverId }
        val spine = document.localElements("itemref")
            .mapNotNull { it.getAttribute("idref").takeIf(String::isNotBlank) }
        return OpfDocument(
            title = document.localElements("title").firstOrNull()?.textContent?.trim().orEmpty(),
            author = document.localElements("creator").firstOrNull()?.textContent?.trim().orEmpty()
                .take(NovelImportLimits.MAX_TITLE_LENGTH),
            manifest = manifest,
            spine = spine,
            coverHref = coverId?.let(manifest::get),
        )
    }

    private fun buildChapters(opf: OpfDocument, entries: Map<String, ByteArray>): List<NovelImportChapter> {
        val chapters = mutableListOf<NovelImportChapter>()
        for (idref in opf.spine) {
            if (chapters.size >= NovelImportLimits.MAX_CHAPTERS) break
            val href = opf.manifest[idref] ?: continue
            val bytes = entries[href] ?: continue
            val paragraphs = NovelHtmlTextExtractor.extract(ByteArrayInputStream(bytes)).withinChapterLimit()
            if (paragraphs.isEmpty()) continue
            chapters += NovelImportChapter(id = href, title = paragraphs.first().take(80), paragraphs = paragraphs)
        }
        check(chapters.isNotEmpty()) { "EPUB 中没有可读的正文" }
        return chapters
    }

    private fun List<String>.withinChapterLimit(): List<String> {
        var total = 0
        return takeWhile { line ->
            total += line.length
            total <= NovelImportLimits.MAX_CHAPTER_CHARS
        }
    }

    private fun resolveHref(baseDir: String, href: String): String {
        val decoded = href.substringBefore('#').substringBefore('?')
        val raw = if (baseDir.isEmpty()) decoded else "$baseDir/$decoded"
        val segments = ArrayDeque<String>()
        for (segment in raw.split('/')) {
            when (segment) {
                "", "." -> Unit
                ".." -> if (segments.isNotEmpty()) segments.removeLast()
                else -> segments.addLast(segment)
            }
        }
        return segments.joinToString("/")
    }

    private fun parseXml(bytes: ByteArray): Document {
        // Reject DOCTYPE outright — EPUB metadata never needs it, and it is the vector for XXE.
        val head = String(bytes, 0, minOf(bytes.size, 512), Charsets.ISO_8859_1)
        require(!head.contains("<!DOCTYPE", ignoreCase = true)) { "EPUB 元数据包含不受支持的 DOCTYPE" }
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = false
        factory.isExpandEntityReferences = false
        factory.isXIncludeAware = false
        // Each feature is best-effort: some Android JDK parsers reject individual flags, but the
        // combination below (plus the empty EntityResolver and DOCTYPE rejection) closes XXE.
        XML_HARDENING.forEach { (feature, value) -> runCatching { factory.setFeature(feature, value) } }
        XML_ATTRIBUTES.forEach { (name, value) -> runCatching { factory.setAttribute(name, value) } }
        val builder = factory.newDocumentBuilder()
        // Empty resolver: never fetch external entities/DTDs, even if a document tries.
        builder.setEntityResolver { _, _ -> InputSource(StringReader("")) }
        return builder.parse(ByteArrayInputStream(bytes))
    }

    private companion object {
        /** Parser features that disable external entity/DTD resolution. */
        val XML_HARDENING: List<Pair<String, Boolean>> = listOf(
            XMLConstants.FEATURE_SECURE_PROCESSING to true,
            "http://xml.org/sax/features/external-general-entities" to false,
            "http://xml.org/sax/features/external-parameter-entities" to false,
            "http://apache.org/xml/features/nonvalidating/load-external-dtd" to false,
            "http://apache.org/xml/features/disallow-doctype-decl" to true,
        )

        /** JAXP properties that block external DTD/schema access on the Android parser. */
        val XML_ATTRIBUTES: List<Pair<String, String>> = listOf(
            "http://javax.xml.XMLConstants/property/accessExternalDTD" to "",
            "http://javax.xml.XMLConstants/property/accessExternalSchema" to "",
        )
    }

    private fun Document.localElements(localName: String): List<Element> {
        val nodes = getElementsByTagName("*")
        return buildList {
            for (index in 0 until nodes.length) {
                val element = nodes.item(index) as? Element ?: continue
                if (element.nodeName.substringAfterLast(':').equals(localName, ignoreCase = true)) add(element)
            }
        }
    }

    private data class OpfDocument(
        val title: String,
        val author: String,
        val manifest: Map<String, String>,
        val spine: List<String>,
        val coverHref: String?,
    )
}
