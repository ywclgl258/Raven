package com.raven.app.feature.browse

import com.raven.app.core.model.SiteException

fun Throwable.isAuthError(): Boolean = this is SiteException.AuthRequired

private val rawHttpUrlError = Regex("^HTTP\\s+(\\d{3})\\s+for\\s+https?://.*$", RegexOption.IGNORE_CASE)

private val errorFallbacks = mapOf(
    SiteException.AuthRequired::class to "此站点需要登录后才能访问",
    SiteException.NotFound::class to "未找到对应内容",
    SiteException.QuotaExceeded::class to "站点配额已达上限，请稍后再试",
    SiteException.TlsError::class to "安全连接验证失败，请检查系统时间或网络环境",
    SiteException.ParseError::class to "页面解析异常，站点结构可能已更新",
    SiteException.Unsupported::class to "当前站点不支持此操作",
    SiteException.Network::class to "网络连接失败，请检查网络或代理设置",
)

private fun sanitizeBrowseMessage(raw: String?, fallback: String): String {
    val text = raw?.trim().orEmpty()
    if (text.isEmpty()) return fallback
    val httpMatch = rawHttpUrlError.matchEntire(text)
    if (httpMatch != null) {
        return "站点响应异常（HTTP ${httpMatch.groupValues[1]}），请稍后重试"
    }
    return text
}

fun Throwable.toBrowseErrorMessage(): String {
    if (this is SiteException.RateLimited) return rateLimitMessage()
    if (this is SiteException.Cancelled) return "请求已取消"
    val fallback = if (this is SiteException.Forbidden) {
        if (isChallenge) "触发站点访问验证，请完成验证或切换代理路线/节点后重试"
        else "访问被站点拒绝或触发限流风控，建议切换代理路线/节点或稍后重试"
    } else {
        errorFallbacks[this::class] ?: "加载失败，请稍后重试"
    }
    return sanitizeBrowseMessage(message, fallback)
}

private fun SiteException.RateLimited.rateLimitMessage(): String {
    val retry = retryAfterSeconds
    if (retry != null && retry > 0L) {
        return "当前路线已触发站点限流，建议切换代理路线/节点，或 ${retry} 秒后重试"
    }
    val sanitized = sanitizeBrowseMessage(message, "")
    return sanitized.takeIf { it.contains("路线") || it.contains("节点") }
        ?: "当前路线已触发站点限流，建议切换代理路线/节点或稍后重试"
}
