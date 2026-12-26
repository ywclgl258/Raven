package com.raven.app.core.media.download

import com.raven.app.core.common.RustParsers
import com.raven.app.core.media.reader.GalleryStorageException
import com.raven.app.core.media.reader.OriginalImageDownloadFailure
import com.raven.app.core.model.DownloadErrorCategory
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.toDownloadErrorCategory
import java.io.EOFException
import java.io.IOException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.security.GeneralSecurityException
import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

enum class DownloadStage {
    PREPARING,
    RESOLVING_PAGE,
    DOWNLOADING_PAGE,
    COMMITTING,
}

data class ClassifiedDownloadFailure(
    val category: DownloadErrorCategory,
    val message: String,
    val retryable: Boolean,
    val retryAtEpochMs: Long? = null,
)

internal class DownloadRetryWait(val failure: ClassifiedDownloadFailure) : Exception(failure.message)

internal class DownloadStopped(val failure: ClassifiedDownloadFailure, cause: Throwable) : Exception(failure.message, cause)

/**
 * Maps typed [SiteException] and I/O/TLS/Storage errors into [DownloadErrorCategory],
 * retryability, backoff intervals, and `Retry-After` `RETRY_WAIT` deadlines.
 */
object DownloadErrorClassifier {
    private data class Limits(val attempts: Int, val inlineMs: Long, val serverMs: Long)

    private val limits by lazy {
        checkNotNull(RustParsers.request(727, { text("LIMITS") }) {
            Limits(int(), long(), long())
        }) { "Rust op 727 unavailable" }
    }

    val MAX_ATTEMPTS: Int get() = limits.attempts
    val MAX_AUTO_WAIT_MS: Long get() = limits.inlineMs
    val MAX_RETRY_AFTER_MS: Long get() = limits.serverMs

    private fun timing(command: String, write: RustParsers.Packet.() -> Unit): Long =
        checkNotNull(RustParsers.request(727, {
            text(command)
            write()
        }) { long() }) { "Rust op 727 unavailable" }

    fun classify(
        error: Throwable,
        stage: DownloadStage = DownloadStage.DOWNLOADING_PAGE,
        nowMs: Long = System.currentTimeMillis(),
    ): ClassifiedDownloadFailure {
        if (error is DownloadStopped) return error.failure
        val facts = facts(error, stage)
        return checkNotNull(facts.native(nowMs)) { "Rust op 720 unavailable" }
    }

    internal enum class Cause {
        NETWORK, LIMIT, TLS, DENIED, CHALLENGE, AUTH, NOT_FOUND, QUOTA, SOURCE, CANCEL, STORAGE, IO, OTHER,
    }

    internal data class Facts(
        val error: Throwable,
        val cause: Cause,
        val original: Boolean,
        val commit: Boolean,
        val handshake: Boolean,
        val security: Boolean,
        val interrupted: Boolean,
    ) {
        private val retrySeconds get() = (error as? SiteException.RateLimited)?.retryAfterSeconds

        fun native(now: Long): ClassifiedDownloadFailure? = RustParsers.request(720, {
            writeFacts(now, MAX_RETRY_AFTER_MS)
        }) { readFailure() }

        fun retry(file: Boolean, now: Long, attempt: Int): DownloadRetry.Inline {
            val result = checkNotNull(RustParsers.request(858, {
                text(if (file) "FILE_ERROR" else "GALLERY_ERROR")
                int(attempt)
                writeFacts(now, null)
            }) {
                val failure = readFailure()
                when (text()) {
                    "FAIL" -> DownloadRetry.Stop(failure)
                    "DEFER" -> DownloadRetry.Defer(failure.also { require(it.retryAtEpochMs != null) })
                    "RETRY" -> DownloadRetry.Inline(
                        failure,
                        int().also { require(it > attempt) },
                        long().also { require(it >= 0) },
                        flag(),
                    )
                    else -> throw IllegalArgumentException("Invalid download retry action")
                }
            }) { "Rust download retry (op 858) unavailable" }
            return when (result) {
                is DownloadRetry.Stop -> throw DownloadStopped(result.failure, error)
                is DownloadRetry.Defer -> throw DownloadRetryWait(result.failure)
                is DownloadRetry.Inline -> result
            }
        }

        private fun RustParsers.Packet.writeFacts(now: Long, maxWaitMs: Long?) {
            text(cause.name)
            flag(original)
            flag(commit)
            flag(handshake)
            flag(security)
            flag(interrupted)
            long(now)
            maxWaitMs?.let(::long)
            flag(retrySeconds != null)
            retrySeconds?.let(::long)
        }

        private fun RustParsers.Frame.readFailure(): ClassifiedDownloadFailure {
            val category = DownloadErrorCategory.valueOf(text())
            val retry = flag()
            val deadline = if (flag()) long() else null
            require(!retry || !original && !nonRetryable(category))
            require(deadline == null || retry && cause == Cause.LIMIT)
            return result(category, retry, deadline)
        }

        private fun nonRetryable(category: DownloadErrorCategory) =
            category != DownloadErrorCategory.NETWORK && category != DownloadErrorCategory.RATE_LIMITED

        fun local(now: Long): ClassifiedDownloadFailure {
            val category = when {
                cause == Cause.TLS && interrupted && !security -> DownloadErrorCategory.NETWORK
                error is SiteException -> error.toDownloadErrorCategory()
                cause == Cause.STORAGE || commit -> DownloadErrorCategory.STORAGE
                security || handshake && !interrupted -> DownloadErrorCategory.TLS
                handshake || cause == Cause.IO -> DownloadErrorCategory.NETWORK
                else -> DownloadErrorCategory.UNKNOWN
            }
            val retry = !original && !nonRetryable(category)
            val deadline = retrySeconds?.takeIf { retry }?.let {
                timing("DEADLINE") {
                    long(now)
                    long(it)
                }
            }
            return result(category, retry, deadline)
        }

        private fun result(category: DownloadErrorCategory, retry: Boolean, deadline: Long?): ClassifiedDownloadFailure {
            val message = error.message.orEmpty().let { if (original) it else it.trim() }
            val detail = when {
                category == DownloadErrorCategory.TLS && cause != Cause.TLS -> "安全连接校验失败，请检查系统时间、证书和网络；未关闭证书验证"
                message.isNotBlank() -> message
                category == DownloadErrorCategory.STORAGE -> "无法写入下载目录，请检查存储空间和权限"
                cause == Cause.TLS && category == DownloadErrorCategory.NETWORK -> "TLS 连接中断，请稍后重试"
                cause == Cause.TLS -> "TLS 安全连接校验失败"
                cause == Cause.NETWORK -> "网络连接失败，请稍后重试"
                cause == Cause.LIMIT -> "原站请求过于频繁，请稍后重试"
                cause == Cause.CHALLENGE -> "站点触发验证挑战，请稍后重试"
                cause == Cause.DENIED -> "访问权限不足，请检查账号或网络"
                cause == Cause.AUTH -> "需要登录验证"
                cause == Cause.NOT_FOUND -> "资源不存在或已被移除"
                cause == Cause.QUOTA -> "原站图片或流量配额已用尽"
                cause == Cause.SOURCE -> "原站页面结构或资源已变化"
                cause == Cause.CANCEL -> "任务已取消"
                handshake -> "TLS 连接中断，请检查网络后重试"
                cause == Cause.IO -> "网络连接中断，请稍后重试"
                else -> "下载失败，请重试"
            }
            return ClassifiedDownloadFailure(category, detail, retry, deadline)
        }
    }

    internal fun facts(failure: Throwable, stage: DownloadStage): Facts {
        val original = failure is OriginalImageDownloadFailure
        val error = (failure as? OriginalImageDownloadFailure)?.siteError ?: failure
        val cause = when (error) {
            is SiteException.Network -> Cause.NETWORK
            is SiteException.RateLimited -> Cause.LIMIT
            is SiteException.TlsError -> Cause.TLS
            is SiteException.Forbidden -> if (error.isChallenge) Cause.CHALLENGE else Cause.DENIED
            is SiteException.AuthRequired -> Cause.AUTH
            is SiteException.NotFound -> Cause.NOT_FOUND
            is SiteException.QuotaExceeded -> Cause.QUOTA
            is SiteException.ParseError, is SiteException.Unsupported -> Cause.SOURCE
            is SiteException.Cancelled -> Cause.CANCEL
            is GalleryStorageException -> Cause.STORAGE
            is IOException -> Cause.IO
            else -> Cause.OTHER
        }
        val chain = when (cause) {
            Cause.TLS -> causeChain(error.cause ?: error)
            Cause.IO, Cause.OTHER -> causeChain(error)
            else -> emptyList()
        }
        return Facts(
            error, cause, original, stage == DownloadStage.COMMITTING,
            handshake = chain.any { it is SSLHandshakeException },
            security = chain.any { it is GeneralSecurityException || it is SSLPeerUnverifiedException },
            interrupted = interrupted(chain),
        )
    }

    fun isTlsConnectionInterruption(error: Throwable): Boolean {
        val chain = causeChain(error)
        return chain.none { it is GeneralSecurityException || it is SSLPeerUnverifiedException } && interrupted(chain)
    }

    private fun interrupted(chain: List<Throwable>): Boolean = chain.any { it is SSLException } && chain.any { error ->
        error is SocketException || error is SocketTimeoutException || error is EOFException ||
            error is SSLHandshakeException && error.message?.lowercase(Locale.US)?.let { message ->
                TRANSIENT_TLS_MARKERS.any(message::contains)
            } == true
    }

    fun exponentialWaitMs(attempt: Int): Long = timing("BACKOFF") { int(attempt) }

    /**
     * Returns the inline delay (ms) if automatic in-worker retry should proceed, or `null` when
     * the failure is non-retryable or the server requested a wait longer than [MAX_AUTO_WAIT_MS]
     * (in which case the caller transitions the download to `RETRY_WAIT`).
     */
    fun automaticDelayMs(
        failure: ClassifiedDownloadFailure,
        nowMs: Long = System.currentTimeMillis(),
    ): Long? = timing("INLINE") {
        flag(failure.retryable)
        long(nowMs)
        flag(failure.retryAtEpochMs != null)
        failure.retryAtEpochMs?.let(::long)
    }.takeUnless { it == -1L }

    fun parseRetryAfterMs(raw: String?, nowMs: Long = System.currentTimeMillis()): Long? {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return null
        value.toLongOrNull()?.let { seconds ->
            return timing("SECONDS") { long(seconds) }
        }
        for (pattern in HTTP_DATE_PATTERNS) {
            val parsed = SimpleDateFormat(pattern, Locale.US).apply {
                timeZone = TimeZone.getTimeZone("GMT")
                isLenient = false
            }.parse(value, ParsePosition(0)) ?: continue
            return timing("DATE") {
                long(parsed.time)
                long(nowMs)
            }
        }
        return null
    }

    private fun causeChain(error: Throwable): List<Throwable> =
        generateSequence(error) { it.cause?.takeUnless { next -> next === it } }
            .take(12)
            .toList()

    private val TRANSIENT_TLS_MARKERS = listOf(
        "readhandshakerecord",
        "connection reset",
        "software caused connection abort",
        "connection timed out",
        "socket closed",
        "broken pipe",
    )

    private val HTTP_DATE_PATTERNS = listOf(
        "EEE, dd MMM yyyy HH:mm:ss zzz",
        "EEEE, dd-MMM-yy HH:mm:ss zzz",
        "EEE MMM d HH:mm:ss yyyy",
    )
}
