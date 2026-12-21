package com.raven.app.sites.comic

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import java.nio.BufferUnderflowException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

/**
 * Pure Hitomi wire-format helpers: `gg.js` image routing, `.nozomi` ID indexes, the 464-byte
 * SHA-256 disk B-Tree nodes, and query-term parsing. No network, JS evaluation, or mutable state.
 *
 * Extracted from [HitomiSitePlugin]'s companion; the plugin keeps thin delegates for its public
 * testing surface.
 */
internal object HitomiProtocol {
    const val MAX_INDEX_BYTES = 16 * 1024 * 1024
    private const val MAX_INDEX_IDS = 2_500_000

    val VALID_FACET_FIELDS = setOf(
        "artist", "group", "series", "character", "tag", "language", "type", "female", "male",
    )
    private val QUERY_TERM_REGEX = Regex("""-?(?:[^\s"]|"[^"]*")+""")
    private val GG_PREFIX_REGEX = Regex("""\bb\s*:\s*['"]([0-9]+/)['"]""")
    private val GG_DEFAULT_REGEX = Regex("""var\s+o\s*=\s*([01])\s*;""")
    private val GG_CASE_BLOCK_REGEX = Regex("""((?:\s*case\s+\d+\s*:\s*)++)o\s*=\s*([01])\s*;\s*break\s*;""")
    private val GG_CASE_NUM_REGEX = Regex("""case\s+(\d+)""")

    /** Pure regex-only `gg.js` parser — remote JavaScript is NEVER evaluated. */
    fun parseGgRouting(script: String): HitomiSitePlugin.RoutingConfig {
        RustParsers.parseText(312, script) {
            val prefix = text()
            val defaultServer = int()
            val overrides = buildMap {
                while (hasRemaining()) {
                    val bucket = int()
                    val server = int()
                    require(bucket in 0..4095 && server in 0..1)
                    put(bucket, server)
                }
            }
            require(defaultServer in 0..1 && overrides.isNotEmpty())
            HitomiSitePlugin.RoutingConfig(prefix, defaultServer, overrides)
        }?.let { return it }
        val prefix = GG_PREFIX_REGEX.find(script)?.groupValues?.get(1)
            ?: throw SiteException.ParseError("Hitomi 图片路由格式已变化（缺少 b 前缀）", siteId = SiteId.HITOMI)
        val defaultServer = GG_DEFAULT_REGEX.find(script)?.groupValues?.get(1)?.toIntOrNull()
            ?: throw SiteException.ParseError("Hitomi 图片路由格式已变化（缺少默认分片）", siteId = SiteId.HITOMI)
        val overrides = HashMap<Int, Int>()
        GG_CASE_BLOCK_REGEX.findAll(script).forEach { block ->
            val targetServer = block.groupValues[2].toInt()
            GG_CASE_NUM_REGEX.findAll(block.groupValues[1]).forEach { caseMatch ->
                val bucket = caseMatch.groupValues[1].toIntOrNull()
                    ?.takeIf { it in 0..4095 }
                    ?: throw SiteException.ParseError("Hitomi 路由桶号越界", siteId = SiteId.HITOMI)
                overrides[bucket] = targetServer
            }
        }
        if (overrides.isEmpty()) {
            throw SiteException.ParseError("Hitomi 图片分片规则不可识别，请更新客户端", siteId = SiteId.HITOMI)
        }
        return HitomiSitePlugin.RoutingConfig(prefix = prefix, defaultServer = defaultServer, overrides = overrides)
    }

    fun decodeNozomiIds(bytes: ByteArray): List<Int> {
        val count = nozomiIdCount(bytes)
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        return List(count) { buffer.readNozomiId() }
    }

    fun sortedNozomiIds(bytes: ByteArray): IntArray {
        val count = nozomiIdCount(bytes)
        RustParsers.binary(318, bytes) {
            IntArray(count) { int().also { id -> require(id > 0) } }
        }?.let { return it }
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        return IntArray(count) { buffer.readNozomiId() }.apply { sort() }
    }

    private fun nozomiIdCount(bytes: ByteArray): Int {
        if (bytes.size % 4 != 0) {
            throw SiteException.ParseError("Hitomi 索引长度无效（非 4 字节对齐）", siteId = SiteId.HITOMI)
        }
        val count = bytes.size / 4
        if (count > MAX_INDEX_IDS) {
            throw SiteException.ParseError("Hitomi 查询结果过多，请使用更具体的关键词", siteId = SiteId.HITOMI)
        }
        return count
    }

    private fun ByteBuffer.readNozomiId(): Int = int.also { id ->
        if (id <= 0) throw SiteException.ParseError("Hitomi 索引编号无效：$id", siteId = SiteId.HITOMI)
    }

    fun orderedMatches(bytes: ByteArray, matches: Set<Int>?, excluded: Set<Int> = emptySet()): List<Int> {
        val selected = ArrayList<Int>()
        forEachRankedId(bytes) { _, id ->
            if ((matches == null || id in matches) && id !in excluded) selected.add(id)
        }
        return selected
    }

    inline fun forEachRankedId(bytes: ByteArray, reverse: Boolean = false, visit: (Int, Int) -> Unit) {
        if (bytes.size % 4 != 0) {
            throw SiteException.ParseError("Hitomi 排行索引长度无效", siteId = SiteId.HITOMI)
        }
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        var byteOffset = if (reverse) bytes.size - 4 else 0
        val step = if (reverse) -4 else 4
        repeat(bytes.size / 4) { index ->
            val id = buffer.getInt(byteOffset)
            if (id <= 0) throw SiteException.ParseError("Hitomi 排行编号无效：$id", siteId = SiteId.HITOMI)
            visit(index, id)
            byteOffset += step
        }
    }

    /** Positive length is a data slice. A zero length points at the next node or a missing leaf. */
    fun lookupNode(bytes: ByteArray, key: ByteArray): Pair<Long, Int> {
        if (key.size == Int.SIZE_BYTES && RustParsers.available) {
            val lookupKey = ByteBuffer.wrap(key).order(ByteOrder.BIG_ENDIAN).int.toLong()
            RustParsers.binary(319, bytes, lookupKey) {
                val offset = long()
                val length = int()
                require(offset >= 0 && length in 0..MAX_INDEX_BYTES)
                offset to length
            }?.let { return it }
        }
        val node = parseBTreeNode(bytes)
        var index = 0
        while (index < node.keys.size && compareUnsignedBytes(key, node.keys[index]) > 0) index++
        return if (index < node.keys.size && compareUnsignedBytes(key, node.keys[index]) == 0) {
            node.data[index]
        } else {
            (node.children.getOrNull(index) ?: 0L) to 0
        }
    }

    fun parseBTreeNode(bytes: ByteArray): HitomiSitePlugin.BTreeNode {
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        fun readCount(): Int {
            val c = buf.int
            if (c !in 0..16) throw SiteException.ParseError("Hitomi 搜索节点无效（count=$c）", siteId = SiteId.HITOMI)
            return c
        }
        return try {
            val keyCount = readCount()
            val keys = List(keyCount) {
                val size = buf.int
                if (size !in 1..32) {
                    throw SiteException.ParseError("Hitomi B-Tree 键长度无效：$size", siteId = SiteId.HITOMI)
                }
                ByteArray(size).also { buf.get(it) }
            }
            val dataCount = readCount()
            if (dataCount != keyCount) {
                throw SiteException.ParseError("Hitomi B-Tree 键值数量不匹配", siteId = SiteId.HITOMI)
            }
            val data = List(dataCount) {
                val offset = buf.long
                val length = buf.int
                if (offset < 0L || length !in 1..MAX_INDEX_BYTES) {
                    throw SiteException.ParseError("Hitomi B-Tree 数据指针越界", siteId = SiteId.HITOMI)
                }
                offset to length
            }
            val children = List(17) {
                val child = buf.long
                if (child < 0L) {
                    throw SiteException.ParseError("Hitomi B-Tree 子节点偏移无效", siteId = SiteId.HITOMI)
                }
                child
            }
            HitomiSitePlugin.BTreeNode(keys = keys, data = data, children = children)
        } catch (e: BufferUnderflowException) {
            throw SiteException.ParseError("Hitomi 搜索节点不完整", siteId = SiteId.HITOMI, cause = e)
        }
    }

    fun compareUnsignedBytes(left: ByteArray, right: ByteArray): Int {
        val minLen = minOf(left.size, right.size)
        for (i in 0 until minLen) {
            val cmp = (left[i].toInt() and 0xFF).compareTo(right[i].toInt() and 0xFF)
            if (cmp != 0) return cmp
        }
        return left.size.compareTo(right.size)
    }

    fun sha256Prefix4(term: String): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(term.toByteArray(Charsets.UTF_8)).copyOf(4)

    fun parseTerms(query: String): List<HitomiSitePlugin.SearchTerm> {
        RustParsers.request(313, {
            text(query.lowercase())
            strings(VALID_FACET_FIELDS)
        }) {
            buildList {
                while (hasRemaining()) add(HitomiSitePlugin.SearchTerm(excluded = int() != 0, value = text()))
            }
        }?.let { return it }
        val terms = ArrayList<HitomiSitePlugin.SearchTerm>()
        for (match in QUERY_TERM_REGEX.findAll(query.lowercase())) {
            val raw = match.value
            val excluded = raw.startsWith('-')
            val cleaned = raw.removePrefix("-").replace("\"", "").replace('_', ' ').trim()
            if (cleaned.isEmpty()) continue
            val colonIdx = cleaned.indexOf(':')
            val facetField = if (colonIdx > 0 && colonIdx < cleaned.lastIndex) {
                cleaned.substring(0, colonIdx).trim()
            } else {
                ""
            }
            if (facetField in VALID_FACET_FIELDS && '/' !in cleaned && '#' !in cleaned) {
                val value = cleaned.substring(colonIdx + 1).trim()
                if (value.isNotEmpty() && value.length <= 200) {
                    terms.add(HitomiSitePlugin.SearchTerm(excluded = excluded, value = "$facetField:$value"))
                }
                continue
            }
            val sanitized = cleaned.replace(INVALID_TERM_CHARS_REGEX, " ")
            val words = if (cleaned.any { it == '/' || it == '#' || it == ':' }) {
                sanitized.split(WHITESPACE_REGEX).filter { it.isNotEmpty() }
            } else {
                listOf(sanitized.trim()).filter { it.isNotEmpty() }
            }
            for (word in words) {
                if (word.length <= 200) {
                    terms.add(HitomiSitePlugin.SearchTerm(excluded = excluded, value = word))
                }
            }
        }
        return terms.distinct()
    }

    private val INVALID_TERM_CHARS_REGEX = Regex("""[/#:]+""")
    private val WHITESPACE_REGEX = Regex("""\s+""")

    private val VALID_POPULAR_PERIODS = setOf("today", "week", "month", "year")

    fun nozomiUrl(
        facet: String,
        popular: Boolean = false,
        period: String = "year",
        language: String? = null,
    ): String {
        val safePeriod = period.lowercase().takeIf { it in VALID_POPULAR_PERIODS } ?: "year"
        val base = ComicUrl.requireParse(HitomiSitePlugin.CDN_BASE, SiteId.HITOMI)
        if (facet.isBlank()) {
            return if (popular) {
                base.addPathSegments("popular/$safePeriod-all.nozomi").toString()
            } else {
                base.addPathSegment("index-all.nozomi").toString()
            }
        }
        val field = facet.substringBefore(':')
        val value = facet.substringAfter(':')
        if (field !in VALID_FACET_FIELDS || value.isBlank()) {
            throw SiteException.Unsupported("Hitomi 不支持此查询范围：$facet", siteId = SiteId.HITOMI)
        }
        return if (field == "language") {
            if (popular) {
                base.addPathSegments("popular/$safePeriod-$value.nozomi").toString()
            } else {
                base.addPathSegment("index-$value.nozomi").toString()
            }
        } else {
            val dir = if (field == "female" || field == "male") "tag" else field
            var builder = base.addPathSegment(dir)
            if (popular) builder = builder.addPathSegments("popular/$safePeriod")
            val suffix = if (!popular && !language.isNullOrBlank()) language.lowercase() else "all"
            val fileName = "${if (field == "female" || field == "male") facet else value}-$suffix.nozomi"
            builder.addPathSegment(fileName).toString()
        }
    }
}
