package com.raven.app.sites.comic

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.model.TagRef

/** Public /classify links and amp_comic_list use the same filter keys. Keep old saved section ids. */
internal object BaozimhFilters {
    private data class Filter(val key: String, val value: String, val labels: List<String>) {
        val id = when (key) {
            "state" -> if (value == "serial") "ongoing" else "completed"
            "type" -> "type_" + if (value == "rexie") "rexue" else value
            else -> "${key}_$value"
        }
        val param get() = "$key=$value"
    }

    private val groups = mapOf("state" to "连载状态", "region" to "地区", "type" to "题材")
    private val filters = listOf(
        Filter("state", "serial", listOf("连载中", "連載中")),
        Filter("state", "pub", listOf("已完结", "已完結")),
        Filter("region", "cn", listOf("国漫", "國漫")),
        Filter("region", "jp", listOf("日本", "日漫")),
        Filter("region", "kr", listOf("韩国", "韓國")),
        Filter("region", "en", listOf("欧美", "歐美")),
        Filter("type", "lianai", listOf("恋爱", "戀愛")),
        Filter("type", "rexie", listOf("热血", "熱血")),
        Filter("type", "qihuan", listOf("奇幻")),
        Filter("type", "dushi", listOf("都市")),
        Filter("type", "xuanhuan", listOf("玄幻")),
        Filter("type", "gufeng", listOf("古风", "古風")),
        Filter("type", "xuanyi", listOf("悬疑", "懸疑")),
        Filter("type", "gaoxiao", listOf("搞笑")),
        Filter("type", "chunai", listOf("纯爱", "純愛")),
        Filter("type", "yineng", listOf("异能", "異能")),
        Filter("type", "juqing", listOf("剧情", "劇情")),
        Filter("type", "kehuan", listOf("科幻")),
        Filter("type", "chuanyue", listOf("穿越")),
        Filter("type", "mouxian", listOf("冒险", "冒險")),
        Filter("type", "tuili", listOf("推理")),
        Filter("type", "wuxia", listOf("武侠", "武俠")),
        Filter("type", "gedou", listOf("格斗", "格鬥")),
        Filter("type", "zhanzheng", listOf("战争", "戰爭")),
        Filter("type", "danuzhu", listOf("大女主")),
        Filter("type", "zongcai", listOf("总裁", "總裁")),
        Filter("type", "hougong", listOf("后宫", "後宮")),
        Filter("type", "richang", listOf("日常")),
        Filter("type", "hanman", listOf("韩漫", "韓漫")),
        Filter("type", "shaonian", listOf("少年")),
        Filter("type", "qita", listOf("其它", "其他")),
    )
    private val byId = filters.associateBy { it.id } + ("type_rexie" to filters.first { it.value == "rexie" })
    private val byName = filters.flatMap { f -> f.labels.map { it to f } }.toMap()
    private val legacyTypes = mapOf("恐怖" to "kongbu", "耽美" to "danmei", "百合" to "baihe")
    private val byParam = filters.associateBy { it.param }

    val sections = filters.map { f ->
        SiteSectionSpec(f.id, f.labels.first(), category = f.id, groupTitle = groups[f.key])
    }

    fun tag(label: String, base: String, namespace: String = ""): TagRef {
        val filter = byName[label]
        return TagRef(label, label, namespace, filter?.let { "$base/classify?${it.param}" }.orEmpty())
    }

    fun resolve(url: ComicUrl): FeedRequest? {
        if (url.encodedPath != "/classify") return null
        val keys = url.queryParams.filter { it.first in groups }
        if (keys.distinctBy { it.first }.size != keys.size) return null
        val parts = keys.filterNot { it.second == "all" }.map { (key, value) ->
            byParam["$key=$value"]?.id ?: return null
        }
        val page = (url.queryParameter("page") ?: "1").toIntOrNull()?.takeIf { it > 0 } ?: return null
        val section = parts.singleOrNull() ?: if (parts.isEmpty()) "popular" else "classify"
        return FeedRequest(SiteId.BAOZIMH, section, category = parts.joinToString("+").ifBlank { null }, page = page)
    }

    /** Maps a saved section id / `key_value` token / raw label back to the `classify` value. */
    fun routeSlug(raw: String?): String? {
        val token = raw?.trim()?.lowercase().orEmpty()
        if (token.isEmpty()) return null
        byId[token]?.let { return it.value }
        byName[token]?.let { return it.value }
        val value = token.substringAfter('_', "")
        return if (value.isNotBlank() && filters.any { it.key == token.substringBefore('_', "") && it.value == value }) {
            value
        } else {
            null
        }
    }

    fun label(value: String): String = filters.firstOrNull { it.value == value }?.labels?.first().orEmpty()

    fun parameters(request: FeedRequest): Map<String, String> {
        val section = request.section.orEmpty().lowercase()
        val raw = request.category?.takeIf(String::isNotBlank) ?: request.advancedFilters.category.orEmpty()
        val selected = byId[section]?.let(::listOf) ?: raw.split('+').mapNotNull {
            byId[it.trim().lowercase()] ?: byName[it.trim()]
        }
        val legacy = legacyTypes[raw.trim()]
        if (selected.isEmpty() && legacy != null) return mapOf("type" to legacy)
        return selected.associate { it.key to it.value }
    }
}
