package com.raven.app.feature.settings

import com.raven.app.core.common.RustParsers
import com.raven.app.core.sitespi.AuthMode
import com.raven.app.feature.settings.auth.CHALLENGE_HOST
import com.raven.app.feature.settings.auth.normalizeAuthHosts

internal const val MAX_COOKIE_EXPORT_BYTES = 1024 * 1024

private class CookieImportOutcome(
    val status: Int,
    val cookies: Map<String, String>,
)

/** Only an explicitly pasted header may lack origin information. Never parse a jar as a header. */
internal fun SiteAccountUiState.parseBrowserCookies(raw: String, fromFile: Boolean = false): Map<String, String> {
    require(raw.length <= MAX_COOKIE_EXPORT_BYTES) { "Cookie 内容过大，请只导出本站数据" }
    val names = requiredCookieNames + optionalCookieNames
    val hosts = normalizeAuthHosts((authMode as? AuthMode.WebViewCookie)?.allowedHosts ?: site?.allHosts.orEmpty()) - CHALLENGE_HOST
    val now = System.currentTimeMillis() / 1000
    val outcome = checkNotNull(
        RustParsers.request(782, {
            text(raw)
            flag(fromFile)
            long(now)
            strings(names)
            strings(hosts)
        }) {
            val status = int()
            val cookies = if (status == 0) {
                val entryCount = count(Int.SIZE_BYTES * 2)
                LinkedHashMap<String, String>(entryCount).apply {
                    repeat(entryCount) {
                        val name = text()
                        val value = text()
                        put(name, value)
                    }
                }
            } else {
                emptyMap()
            }
            CookieImportOutcome(status, cookies)
        },
    ) { "Rust browser cookie import (op 782) unavailable" }
    return when (outcome.status) {
        0 -> outcome.cookies
        1 -> throw IllegalArgumentException("Cookie JSON 格式无效，请重新导出")
        2 -> throw IllegalArgumentException("请选择浏览器导出的 Cookie 数组或 cookies 文件")
        else -> error("Unexpected Rust cookie import status: ${outcome.status}")
    }
}
