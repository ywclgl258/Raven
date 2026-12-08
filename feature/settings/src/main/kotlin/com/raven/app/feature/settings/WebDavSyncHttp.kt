package com.raven.app.feature.settings

import com.raven.app.core.network.awaitResponse
import com.raven.app.core.security.WebDavConfig
import com.raven.app.core.security.WebDavCredentialStore
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

private val PROPFIND_BODY = "".toRequestBody("application/xml".toMediaType())
private const val MAX_REDIRECTS = 5
private val REDIRECT_STATUS_CODES = setOf(301, 302, 303, 307, 308)

internal suspend fun WebDavSyncClient.testConnection(rawConfig: WebDavConfig): WebDavSyncOutcome =
    withContext(dispatchers.io) {
        try {
            val config = assertNormalized(rawConfig)
            val origin = originOf(config)
            val request = Request.Builder()
                .url(directoryUrl(config))
                .method("PROPFIND", PROPFIND_BODY)
                .header("Depth", "0")
                .header("Authorization", Credentials.basic(config.username, config.password, Charsets.UTF_8))
                .header("User-Agent", userAgent())
                .build()

            executeFollowingSafeRedirects(request, origin).use { response ->
                when {
                    response.code in 200..299 ->
                        WebDavSyncOutcome.Connected("WebDAV 服务连接正常 (HTTP ${response.code})")
                    response.code == 401 || response.code == 403 ->
                        WebDavSyncOutcome.Error("WebDAV 账号或密码认证失败 (HTTP ${response.code})")
                    response.code == 405 -> {
                        // Some lightweight servers reject PROPFIND with 405; verify file endpoint with HEAD
                        probeRemoteFileWithHead(config, origin)
                    }
                    else ->
                        WebDavSyncOutcome.Error("WebDAV 服务返回 HTTP ${response.code}")
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            WebDavSyncOutcome.Error(e.message ?: "无法连接 WebDAV 服务器", cause = e)
        }
    }

private suspend fun WebDavSyncClient.probeRemoteFileWithHead(config: WebDavConfig, origin: WebDavOrigin): WebDavSyncOutcome {
    val request = Request.Builder()
        .url(remoteFileUrl(config))
        .head()
        .header("Authorization", Credentials.basic(config.username, config.password, Charsets.UTF_8))
        .header("User-Agent", userAgent())
        .build()
    return executeFollowingSafeRedirects(request, origin).use { headResp ->
        when (headResp.code) {
            in 200..299 -> WebDavSyncOutcome.Connected("WebDAV 服务连接正常，远端已有备份")
            404 -> WebDavSyncOutcome.Connected("WebDAV 服务认证正常（远端尚未创建备份）")
            401, 403 -> WebDavSyncOutcome.Error("WebDAV 账号或密码认证失败 (HTTP ${headResp.code})")
            else -> WebDavSyncOutcome.Error("WebDAV 服务返回 HTTP ${headResp.code}")
        }
    }
}

internal fun WebDavSyncClient.fileRequest(config: WebDavConfig, url: HttpUrl = remoteFileUrl(config)): Request.Builder =
    Request.Builder()
        .url(url)
        .header("Authorization", Credentials.basic(config.username, config.password, Charsets.UTF_8))
        .header("Cache-Control", "no-cache")
        .header("User-Agent", userAgent())

internal fun WebDavSyncClient.syncTargetKey(config: WebDavConfig): String =
    webDavTargetKey(remoteFileUrl(config), config.username)

internal fun WebDavSyncClient.matchesTarget(draft: WebDavConfig, targetKey: String): Boolean =
    targetKey.isNotEmpty() && runCatching { syncTargetKey(assertNormalized(draft)) == targetKey }.getOrDefault(false)

/** Normalizes the raw config and rejects values the client cannot safely address. */
internal fun WebDavSyncClient.assertNormalized(rawConfig: WebDavConfig): WebDavConfig {
    val normalized = WebDavCredentialStore.validateAndNormalize(rawConfig)
    if (normalized.endpointUrl.toHttpUrlOrNull() == null) {
        throw IOException("WebDAV 服务器地址无法解析")
    }
    return normalized
}

internal fun WebDavSyncClient.userAgent(): String = "Raven/${appInfo.versionName} (Android)"

/**
 * Executes [request], following up to [MAX_REDIRECTS] redirects **manually** so that each hop
 * is origin-checked before anything is sent. Because automatic redirects are disabled on
 * [syncClient], OkHttp itself can never replay a PUT body or Authorization header to a
 * foreign host or an `http://` downgrade.
 *
 * 307 / 308 preserve the method and body and are followed after the origin check. 301 / 302 /
 * 303 cannot silently degrade a `PUT` into a body-less `GET` — that would make a rejected
 * upload look successful (and drop the ciphertext), so they abort the operation instead.
 */
internal suspend fun WebDavSyncClient.executeFollowingSafeRedirects(
    request: Request,
    origin: WebDavOrigin,
): Response {
    var current = request
    var hops = 0
    while (true) {
        val response = syncClient.newCall(current).awaitResponse()
        val code = response.code
        if (code !in REDIRECT_STATUS_CODES) {
            if (!response.request.url.isSameOriginAs(origin)) {
                response.close()
                throw WebDavOriginViolationException()
            }
            return response
        }

        val location = response.header("Location")
        response.close()
        if (current.header("If-Match") != null || current.header("If-None-Match") != null) {
            throw RemoteChangedException()
        }
        if (location.isNullOrBlank()) throw IOException("WebDAV 返回了缺少 Location 的重定向 (HTTP $code)")
        if (hops >= MAX_REDIRECTS) throw IOException("WebDAV 重定向次数过多，已中止操作")

        val nextUrl = current.url.resolve(location)
            ?: throw WebDavOriginViolationException()
        if (!nextUrl.isSameOriginAs(origin)) throw WebDavOriginViolationException()

        if (code != 307 && code != 308) {
            // Only a body-less request may be re-issued as GET; a PUT must fail loudly.
            if (current.method != "GET" && current.method != "HEAD") {
                throw IOException(
                    "WebDAV 以 HTTP $code 重定向写入请求，无法在保留备份内容的前提下继续，已中止上传",
                )
            }
            current = current.newBuilder().url(nextUrl).get().build()
        } else {
            current = current.newBuilder().url(nextUrl).build()
        }
        hops++
    }
}

internal data class WebDavOrigin(
    val host: String,
    val effectivePort: Int,
)

internal class WebDavOriginViolationException :
    IOException("WebDAV 重定向跳转到非目标域名、非目标端口或降级为非 HTTPS，已拒绝转发请求与备份内容")

/**
 * Resolves the remote backup resource by appending [WebDavConfig.remoteFileName] as a URL
 * **path segment**. A query string or `#fragment` present on the configured directory can
 * therefore never swallow or rename the file (e.g. `…/dav?token=x` -> `…/dav/raven-sync.rvnbk?token=x`).
 */
internal fun remoteFileUrl(config: WebDavConfig): HttpUrl {
    val base = config.endpointUrl.toHttpUrlOrNull()
        ?: throw IOException("WebDAV 服务器地址无效")
    val basePath = base.encodedPath.ifEmpty { "/" }.let { if (it.endsWith('/')) it else "$it/" }
    return base.newBuilder()
        .encodedPath(basePath)
        .addPathSegment(config.remoteFileName)
        .fragment(null)
        .build()
}

/**
 * The configured collection itself: same path with a trailing slash, query preserved,
 * fragment dropped so a literal `#` in the setting cannot truncate the request target.
 */
private fun directoryUrl(config: WebDavConfig): HttpUrl {
    val base = config.endpointUrl.toHttpUrlOrNull()
        ?: throw IOException("WebDAV 服务器地址无效")
    val basePath = base.encodedPath.ifEmpty { "/" }.let { if (it.endsWith('/')) it else "$it/" }
    return base.newBuilder()
        .encodedPath(basePath)
        .fragment(null)
        .build()
}

internal fun originOf(config: WebDavConfig): WebDavOrigin {
    val url = config.endpointUrl.toHttpUrlOrNull()
        ?: throw IOException("WebDAV 服务器地址无效")
    if (!url.isHttps) throw IOException("WebDAV 服务器地址必须使用 HTTPS")
    return WebDavOrigin(
        host = url.host.lowercase(Locale.ROOT),
        effectivePort = url.effectivePort(),
    )
}

internal fun originLabel(config: WebDavConfig): String {
    val url = config.endpointUrl.toHttpUrlOrNull()
        ?: return config.endpointUrl
    return buildString {
        append(url.host)
        val port = url.effectivePort()
        if (port != 443) append(':').append(port)
        append(url.encodedPath.ifEmpty { "/" })
    }
}

/**
 * Exact-origin comparison: scheme must be `https`, host must match byte-for-byte
 * (case-insensitive), and the **effective** port must match (implicit 443 included).
 */
private fun HttpUrl.isSameOriginAs(origin: WebDavOrigin): Boolean =
    isHttps && host.equals(origin.host, ignoreCase = true) && effectivePort() == origin.effectivePort

/**
 * Effective port. OkHttp may report `-1` for an unspecified port, so the scheme default is
 * filled in explicitly; `https://host` and `https://host:443` must compare as equal.
 */
private fun HttpUrl.effectivePort(): Int = when {
    port > 0 -> port
    scheme.equals("https", ignoreCase = true) -> 443
    scheme.equals("http", ignoreCase = true) -> 80
    else -> -1
}

internal suspend fun readBoundedBytes(
    input: java.io.InputStream,
    maxBytes: Int,
): ByteArray {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(16 * 1024)
    val coroutineCtx = currentCoroutineContext()
    input.use { stream ->
        while (true) {
            coroutineCtx.ensureActive()
            val read = stream.read(buffer)
            if (read < 0) break
            if (out.size() + read > maxBytes) {
                throw IOException("远端备份超过安全体积上限，已停止下载")
            }
            out.write(buffer, 0, read)
        }
    }
    return out.toByteArray()
}
