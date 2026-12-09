package com.raven.app.core.security

import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.SiteId

/** Portable settings allowlist + saved-search filter rules (never credentials or local paths). */

/**
 * Numeric setting rules are table-driven so adding a bounded setting never grows the
 * validation branch count (AGENTS.md §2.1: 禁止面条式 if 链).
 */
private val FLOAT_SETTING_RULES: Map<String, ClosedFloatingPointRange<Float>> = mapOf(
    "default_playback_speed" to 0.25f..3.0f,
    "native_speed" to 0.25f..3.0f,
    "audio_playback_speed" to 0.25f..3.0f,
    "subtitle_font_scale" to 0.5f..2.0f,
    "subtitle_bottom_margin_fraction" to 0.0f..0.30f,
    "subtitle_stroke_alpha" to 0.0f..1.0f,
)

private val INT_SETTING_RULES: Map<String, IntRange> = mapOf(
    "reader_prefetch_pages" to 1..20,
    "offline_cleanup_days" to 0..365,
    "series_auto_cache_count" to 1..20,
    "volume_boost_percent" to 100..200,
    "series_retention_max_chapters" to 0..1000,
    "audio_seek_step_seconds" to 1..120,
)

private val ENUM_SETTING_RULES: Map<String, Set<String>> = mapOf(
    "novel_font_family" to setOf("SANS", "SERIF", "MONO", "SYSTEM"),
    "novel_page_animation" to setOf("SLIDE", "FADE", "NONE"),
)

/** Single-site keys carry one [SiteId]; they are validated only when non-blank. */
private val SINGLE_SITE_SETTING_KEYS: Set<String> = setOf(
    "active_site_id",
    "startup_default_site_id",
)

internal fun BackupValidationContext.validateSettings(settings: Map<String, String>) {
    for ((key, value) in settings) {
        checkRule(isAllowedSettingKey(key)) { "备份包含不受支持或敏感的设置键：$key" }
        checkRule(value.length <= BackupValidator.MAX_ID_LENGTH) { "设置项 $key 值过长" }
        if (key in BackupValidator.BOOLEAN_SETTINGS_KEYS) {
            checkRule(value == "true" || value == "false") { "布尔设置项 $key 值无效：$value" }
        }
        FLOAT_SETTING_RULES[key]?.let { range ->
            val parsed = value.toFloatOrNull()
            checkRule(parsed != null && parsed in range) { "设置项 $key 值无效：$value" }
        }
        INT_SETTING_RULES[key]?.let { range ->
            val parsed = value.toIntOrNull()
            checkRule(parsed != null && parsed in range) { "设置项 $key 值无效：$value" }
        }
        ENUM_SETTING_RULES[key]?.let { allowed ->
            checkRule(value in allowed) { "设置项 $key 值无效：$value" }
        }
        if (key in SINGLE_SITE_SETTING_KEYS && value.isNotBlank()) {
            validateSite(parseSiteIdOrThrow(value))
        }
        if (key in BackupValidator.SITE_LIST_SETTINGS_KEYS) {
            parseSiteIdList(value).forEach(::validateSite)
        }
    }
}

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
