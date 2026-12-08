package com.raven.app.core.security

import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.SiteId

/** Portable settings allowlist + saved-search filter rules (never credentials or local paths). */

internal fun BackupValidationContext.validateSettings(settings: Map<String, String>) {
    for ((key, value) in settings) {
        checkRule(isAllowedSettingKey(key)) { "备份包含不受支持或敏感的设置键：$key" }
        checkRule(value.length <= BackupValidator.MAX_ID_LENGTH) { "设置项 $key 值过长" }
        if (key in BackupValidator.BOOLEAN_SETTINGS_KEYS) {
            checkRule(value == "true" || value == "false") { "布尔设置项 $key 值无效：$value" }
        }
        if (key == "default_playback_speed" || key == "native_speed") {
            val parsed = value.toFloatOrNull()
            checkRule(parsed != null && parsed in 0.25f..3.0f) { "默认倍速设置无效：$value" }
        }
        if ((key == "active_site_id" || key == "startup_default_site_id") && value.isNotBlank()) {
            validateSite(parseSiteIdOrThrow(value))
        }
        if (key in BackupValidator.SITE_LIST_SETTINGS_KEYS) {
            parseSiteIdList(value).forEach(::validateSite)
        }
        if (key == "reader_prefetch_pages") {
            val parsed = value.toIntOrNull()
            checkRule(parsed != null && parsed in 1..20) { "预读页数设置无效：$value" }
        }
        if (key == "offline_cleanup_days") {
            val parsed = value.toIntOrNull()
            checkRule(parsed != null && parsed in 0..365) { "离线清理天数设置无效：$value" }
        }
        if (key == "series_auto_cache_count") {
            val parsed = value.toIntOrNull()
            checkRule(parsed != null && parsed in 1..20) { "连载自动预缓存数设置无效：$value" }
        }
        if (key == "subtitle_font_scale") {
            val parsed = value.toFloatOrNull()
            checkRule(parsed != null && parsed in 0.5f..2.0f) { "字幕缩放设置无效：$value" }
        }
        if (key == "subtitle_bottom_margin_fraction") {
            val parsed = value.toFloatOrNull()
            checkRule(parsed != null && parsed in 0.0f..0.30f) { "字幕底部边距设置无效：$value" }
        }
        if (key == "subtitle_stroke_alpha") {
            val parsed = value.toFloatOrNull()
            checkRule(parsed != null && parsed in 0.0f..1.0f) { "字幕描边透明度设置无效：$value" }
        }
        if (key == "volume_boost_percent") {
            val parsed = value.toIntOrNull()
            checkRule(parsed != null && parsed in 100..200) { "音量放大设置无效：$value" }
        }
        if (key == "series_retention_max_chapters") {
            val parsed = value.toIntOrNull()
            checkRule(parsed != null && parsed in 0..1000) { "连载留存章节数设置无效：$value" }
        }
        when (key) {
            "audio_playback_speed" -> {
                val parsed = value.toFloatOrNull()
                checkRule(parsed != null && parsed in 0.25f..3.0f) { "音频默认倍速设置无效：$value" }
            }
            "audio_seek_step_seconds" -> {
                val parsed = value.toIntOrNull()
                checkRule(parsed != null && parsed in 1..120) { "音频快进步长设置无效：$value" }
            }
            "novel_font_family" -> checkRule(value in NOVEL_FONT_FAMILIES) { "小说字体设置无效：$value" }
            "novel_page_animation" -> checkRule(value in NOVEL_PAGE_ANIMATIONS) { "小说翻页动画设置无效：$value" }
            else -> Unit
        }
    }
}

private val NOVEL_FONT_FAMILIES = setOf("SANS", "SERIF", "MONO", "SYSTEM")
private val NOVEL_PAGE_ANIMATIONS = setOf("SLIDE", "FADE", "NONE")

internal fun BackupValidationContext.validateFilters(filters: AdvancedSearchFilters) {
    checkRule(filters.includeTags.size + filters.excludeTags.size <= 200) { "筛选标签过多" }
    checkRule((filters.includeTags + filters.excludeTags).all { it.length in 1..200 }) { "筛选标签长度无效" }
    filters.year?.let { checkRule(it in 1900..2200) { "年份筛选超出范围：$it" } }
    filters.month?.let { checkRule(it in 1..12) { "月份筛选超出范围：$it" } }
    filters.minDurationMinutes?.let { checkRule(it >= 0) { "最小时长无效" } }
    filters.maxDurationMinutes?.let { max ->
        checkRule(max >= 0) { "最大时长无效" }
        val min = filters.minDurationMinutes ?: 0
        checkRule(max == 0 || min <= max) { "时长范围无效" }
    }
    filters.minPages?.let { checkRule(it >= 0) { "最小页数无效" } }
    filters.maxPages?.let { max ->
        checkRule(max >= 0) { "最大页数无效" }
        val min = filters.minPages ?: 0
        checkRule(max == 0 || min <= max) { "页数范围无效" }
    }
    filters.minRating?.let { checkRule(it in 0..5) { "最低评分超出范围：$it" } }
    filters.brand?.let { checkRule(it.length <= 200) { "品牌筛选过长" } }
    filters.category?.let { checkRule(it.length <= 200) { "分类筛选过长" } }
}

private fun isAllowedSettingKey(key: String): Boolean {
    if (key in BackupValidator.ALLOWED_SETTINGS_KEYS) return true
    if (key.startsWith("legacy_subscription_order_")) {
        val sitePart = key.removePrefix("legacy_subscription_order_")
        return sitePart.isNotBlank() && sitePart.all { it.isLetterOrDigit() || it == '-' || it == '_' }
    }
    return false
}

private fun parseSiteIdOrThrow(raw: String): SiteId {
    val cleaned = raw.trim()
    if (cleaned.isEmpty()) throw BackupValidationException("备份站点 ID 不能为空")
    return try {
        SiteId.of(cleaned)
    } catch (error: IllegalArgumentException) {
        throw BackupValidationException(error.message ?: "备份站点 ID 无效：$raw")
    }
}

private fun parseSiteIdList(raw: String): List<SiteId> {
    val trimmed = raw.trim()
    if (trimmed.isEmpty() || trimmed == "[]") return emptyList()
    val unwrapped = if (trimmed.startsWith('[') && trimmed.endsWith(']')) {
        trimmed.substring(1, trimmed.length - 1)
    } else {
        trimmed
    }
    return unwrapped.split(',')
        .map { it.trim().trim('"').trim() }
        .filter { it.isNotEmpty() }
        .map(::parseSiteIdOrThrow)
}
