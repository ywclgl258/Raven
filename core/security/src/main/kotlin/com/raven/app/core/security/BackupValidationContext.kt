package com.raven.app.core.security

import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.RavenBackupPayload
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry
import kotlin.reflect.KProperty1

/**
 * Mutable validation state and shared invariant helpers for one [BackupValidator.validate] run.
 * Extension validators live in `BackupValidatorCollections` / `BackupValidatorLibrary` /
 * `BackupValidatorSettings`; every one of them reports through [checkRule] and registers sites
 * through [validateSite], so the final [BackupSummary] sees the same site set.
 */
internal class BackupValidationContext(
    val registry: SiteRegistry,
    private val pages: (String) -> Sequence<RavenBackupPayload> = { emptySequence() },
    private val onPage: (String, RavenBackupPayload) -> Unit = { _, _ -> },
) {
    val sitesPresent = LinkedHashSet<SiteId>()

    /** Keep counters and identity sets local to the collection validator across all its pages. */
    inline fun <T> validateRecords(
        field: KProperty1<RavenBackupPayload, List<T>>,
        maximum: Int = Int.MAX_VALUE,
        label: String = field.name,
        validate: (T) -> Unit,
    ): Int {
        var count = 0
        for (page in pages(field.name)) {
            val records = field.get(page)
            checkRule(records.size <= maximum - count) { "${label}超过上限 ($maximum)" }
            records.forEach(validate)
            count += records.size
            if (records.isNotEmpty()) onPage(field.name, page)
        }
        return count
    }

    inline fun checkRule(condition: Boolean, lazyMessage: () -> String) {
        if (!condition) throw BackupValidationException(lazyMessage())
    }

    fun validateSite(siteId: SiteId) {
        val supported = siteId.isLocal || siteId.isRetired || registry.knownDescriptor(siteId) != null
        checkRule(supported) { "备份包含未知来源站点：${siteId.value}" }
        sitesPresent.add(siteId)
    }

    fun validateSiteUrl(url: String, siteId: SiteId, allowBlank: Boolean = true, allowRelative: Boolean = false) {
        checkRule(url.length <= BackupValidator.MAX_URL_LENGTH) { "备份地址超过最大长度限制" }
        if (url.isBlank()) {
            checkRule(allowBlank) { "备份作品地址不能为空" }
            return
        }
        if (siteId.isLocal) {
            checkRule(BackupValidator.LOCAL_ITEM_URI_REGEX.matches(url)) {
                "本地备份地址格式无效：$url"
            }
            return
        }
        if (allowRelative && url.startsWith('/') && !url.startsWith("//")) {
            return
        }
        checkRule(UrlSanitizer.isHttpsUrl(url)) {
            "备份地址必须为合法的 HTTPS 链接：$url"
        }
        val host = UrlSanitizer.extractHost(url).orEmpty()
        checkRule(hostMatchesSite(siteId, host)) {
            "备份作品地址域名 ($host) 不属于来源站点 (${siteId.value})"
        }
    }

    fun validateOptionalImageUrl(url: String, siteId: SiteId) {
        if (url.isBlank()) return
        checkRule(url.length <= BackupValidator.MAX_URL_LENGTH) { "备份图片地址过长" }
        if (siteId.isLocal && BackupValidator.LOCAL_PAGE_OR_ITEM_URI_REGEX.matches(url)) return
        checkRule(UrlSanitizer.isHttpsUrl(url)) {
            "备份图片地址必须为合法的 HTTPS 链接：$url"
        }
    }

    fun validateMediaItem(item: MediaItem) {
        validateSite(item.siteId)
        checkRule(item.id.isNotBlank() && item.id.length <= BackupValidator.MAX_ID_LENGTH) { "作品 ID 无效" }
        checkRule(item.title.length <= BackupValidator.MAX_TEXT_LENGTH) { "作品标题过长" }
        validateSiteUrl(item.url, item.siteId, allowBlank = true, allowRelative = true)
        validateOptionalImageUrl(item.coverUrl, item.siteId)
    }

    private fun hostMatchesSite(siteId: SiteId, host: String): Boolean {
        if (host.isBlank()) return false
        val retired = SiteId.RETIRED_HOSTS[siteId]
        if (retired != null) {
            val bare = retired.removePrefix("www.")
            return host == bare || host == "www.$bare"
        }
        return registry.knownDescriptor(siteId)?.matchesRequestHost(host) == true
    }
}
