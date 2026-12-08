package com.raven.app.feature.player

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.network.awaitResponse
import com.raven.app.core.sitespi.LruCache
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * DLsite 作品页抓取器（R18 页面仅允许登录/年龄确认后的浏览器访问，这里抓公开作品页）。
 *
 * 使用无站点 Cookie 的 [client]（[RavenOkHttpPool.externalApiClient]），不携带任何 Raven 站点凭据，
 * 响应按商品编号缓存 [CACHE_TTL_MS]，避免重复打开详情面板时反复请求。
 */
class DlsiteDetailClient(
    private val client: OkHttpClient,
) {
    private val cache = LruCache<String, DlsiteWorkDetail>(maxEntries = 24, ttlMs = CACHE_TTL_MS)

    suspend fun load(productCode: String): DlsiteWorkDetail {
        val normalized = productCode.uppercase()
        cache.get(normalized)?.let { return it }
        val detail = fetch(normalized)
        cache.put(normalized, detail)
        return detail
    }

    private suspend fun fetch(productCode: String): DlsiteWorkDetail = withContext(Dispatchers.IO) {
        val url = DlsiteWorkIds.productUrl(productCode)
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept-Language", "ja,zh-CN;q=0.8,en;q=0.6")
            .header("Accept", "text/html,application/xhtml+xml")
            .build()
        try {
            client.newCall(request).awaitResponse().use { response ->
                if (!response.isSuccessful) {
                    throw DlsiteDetailException("DLsite 返回 HTTP ${response.code}，作品页可能已下架")
                }
                val html = response.body.string()
                DlsiteDetailParser.parse(html, productCode)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: DlsiteDetailException) {
            throw failure
        } catch (failure: IOException) {
            RavenLog.w("DlsiteDetail", "fetch failed for $productCode: ${failure.javaClass.simpleName}")
            throw DlsiteDetailException("无法连接 DLsite，请检查网络或代理后重试", failure)
        }
    }

    private companion object {
        const val CACHE_TTL_MS = 30L * 60L * 1_000L
        const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Mobile Safari/537.36"
    }
}

/** 用户可见的 DLsite 抓取失败（网络/下架/页面结构变化）。 */
class DlsiteDetailException(message: String, cause: Throwable? = null) : Exception(message, cause)
