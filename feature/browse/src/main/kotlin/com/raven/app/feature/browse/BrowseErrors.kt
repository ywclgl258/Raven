package com.raven.app.feature.browse

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.SiteException
import com.raven.app.core.network.SiteHttpErrorMapper
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeoutException

internal data class BrowseFailure(
    val message: String,
    val authRequired: Boolean = false,
    val connectionIssue: Boolean = false,
)

fun Throwable.isAuthError(): Boolean = this is SiteException.AuthRequired

private const val GenericFailureMessage = "加载失败，请稍后重试"
private const val TlsFailureMessage = "安全连接验证失败，请检查系统时间或网络环境"
private val rawHttpUrlError = Regex("^HTTP\\s+(\\d{3})\\s+for\\s+https?://.*$", RegexOption.IGNORE_CASE)
private val errorFallbacks = mapOf(
    SiteException.AuthRequired::class to "此站点需要登录后才能访问",
    SiteException.Cancelled::class to "请求已取消",
    SiteException.NotFound::class to "未找到对应内容",
    SiteException.QuotaExceeded::class to "站点配额已达上限，请稍后再试",
    SiteException.TlsError::class to TlsFailureMessage,
    SiteException.ParseError::class to "页面解析异常，站点结构可能已更新",
    SiteException.TruncatedCatalog::class to "站点内容目录不完整，部分内容可能未加载",
    SiteException.Unsupported::class to "当前站点不支持此操作",
    SiteException.Network::class to "网络连接失败，请检查网络或代理设置",
)

/** Retains the formatted site message for discovery, directory, and channel lists. */
fun Throwable.toBrowseErrorMessage(): String {
    if (this is IOException || this is TimeoutException || (this is SiteException.Network && cause != null)) {
        return toBrowseFailure().message
    }
    val fallback = fallbackBrowseMessage()
    if (this is SiteException.RateLimited || this is SiteException.Cancelled) return fallback
    val text = message?.trim().orEmpty()
    if (text.isEmpty()) return fallback
    val status = rawHttpUrlError.matchEntire(text)?.groupValues?.get(1) ?: return text
    return "站点响应异常（HTTP $status），请稍后重试"
}

// Auth errors may also contain account URLs. Only display fixed labels for known access states.
private fun SiteException.AuthRequired.gateMessage(): String = when {
    "本站年龄确认" in message -> if ("已授权自动恢复" in message) {
        "本站年龄确认已授权自动恢复。可在设置的「管理站点访问」中关闭。"
    } else {
        "本站年龄确认尚未授权自动恢复，请先手动确认。"
    }
    "暂未放行" in message -> "已登录共享账号，本站暂未放行。请核对访问权限。"
    "会话已失效" in message -> "本站会话已失效，请重新登录。"
    else -> errorFallbacks.getValue(SiteException.AuthRequired::class)
}

private fun Throwable.fallbackBrowseMessage(): String = when (this) {
    is SiteException.AuthRequired -> gateMessage()
    is SiteException.RateLimited -> rateLimitMessage()
    is SiteException.Forbidden -> if (isChallenge) {
        "触发站点访问验证，请完成验证或切换代理路线/节点后重试"
    } else {
        "访问被站点拒绝或触发限流风控，建议切换代理路线/节点或稍后重试"
    }
    else -> errorFallbacks[this::class] ?: GenericFailureMessage
}

internal fun Throwable.recordBrowseFailure(operation: String, deviceConnected: Boolean?): BrowseFailure {
    RavenLog.w("Browse", operation, this)
    return toBrowseFailure(deviceConnected)
}

internal fun Throwable.toBrowseFailure(deviceConnected: Boolean? = null): BrowseFailure {
    val error = SiteHttpErrorMapper.fromThrowable(this)
    if (error is SiteException.Network) return networkFailure(error, deviceConnected)
    if (error is SiteException.RegionRestricted) return BrowseFailure(error.message, connectionIssue = true)
    val message = if (error is SiteException.Forbidden) {
        if (error.isChallenge) "站点要求完成人机验证。" else "站点拒绝访问，请调整网络路线或稍后重试。"
    } else {
        error.fallbackBrowseMessage()
    }
    return BrowseFailure(
        message,
        authRequired = error is SiteException.AuthRequired,
        connectionIssue = error is SiteException.TlsError,
    )
}

private fun Throwable.networkFailure(error: SiteException.Network, deviceConnected: Boolean?): BrowseFailure {
    if (SiteHttpErrorMapper.isTlsFailure(error)) return BrowseFailure(TlsFailureMessage, connectionIssue = true)
    // A mapped HTTP status error (5xx) has no transport cause: the server answered, so keep the status
    // message instead of claiming the device cannot reach the site.
    if (error.cause == null) {
        val text = error.message.trim()
        val status = rawHttpUrlError.matchEntire(text)?.groupValues?.get(1)
        val message = if (status != null) "站点响应异常（HTTP $status），请稍后重试" else text.ifBlank { GenericFailureMessage }
        return BrowseFailure(message)
    }
    val causes = generateSequence(error.cause) { it.cause }.take(12).toList()
    val transportFailure = causes.any { it is IOException || it is TimeoutException }
    if (!transportFailure && error.cause === this) return BrowseFailure(GenericFailureMessage)
    val message = when {
        deviceConnected == false && transportFailure -> "设备未连接网络。可以查看已下载的作品。"
        causes.any { it.isTransportTimeout() } -> "连接站点超时，请稍后重试。"
        causes.any { it is UnknownHostException } -> "无法解析站点地址，请重试或切换站点。"
        else -> "无法连接此站点，请重试或切换站点。"
    }
    return BrowseFailure(message, connectionIssue = true)
}

private fun Throwable.isTransportTimeout(): Boolean =
    this is SocketTimeoutException || this is TimeoutException ||
        (this is InterruptedIOException && message == "timeout") // OkHttp's whole-call timeout

private fun SiteException.RateLimited.rateLimitMessage(): String {
    val retry = retryAfterSeconds
    return if (retry != null && retry > 0L) "已触发站点限流，请等待 $retry 秒后再试"
    else "已触发站点限流，请稍后再试"
}
