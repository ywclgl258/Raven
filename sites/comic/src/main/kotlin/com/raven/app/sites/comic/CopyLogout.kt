package com.raven.app.sites.comic

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.suspendRunCatching

internal suspend fun HttpClientAdapter.logoutCopyAccount(
    siteId: SiteId,
    apiHosts: Iterable<String>,
    headers: () -> Map<String, String>,
) {
    val signedOut = apiHosts.any { host ->
        suspendRunCatching {
            postForm(
                url = "https://$host/api/v3/logout",
                fields = emptyMap(),
                siteId = siteId,
                headers = headers(),
                followRedirects = false,
            ).isSuccessful
        }.getOrDefault(false)
    }
    if (!signedOut) RavenLog.w(siteId.value, "远端登出未获确认，本机仍将退出登录")
}
