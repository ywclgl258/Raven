package com.raven.app.core.sitespi

import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import java.io.IOException
import java.net.URI
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/** Rechecked after network pacing, including a privacy or source change while queued. */
class AccountDispatchGuard internal constructor(val check: suspend () -> Unit) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<AccountDispatchGuard>
}

enum class AccountOutcome { VERIFIED, ALREADY_SET, CHANGED, UNVERIFIED, BUSY }

class AccountReview internal constructor(
    val username: String,
    val status: String,
    val choices: List<String>,
    private val apply: suspend (Int) -> AccountOutcome,
) {
    private val consumed = AtomicBoolean()
    suspend fun confirm(index: Int): AccountOutcome {
        if (index !in choices.indices || !consumed.compareAndSet(false, true)) return AccountOutcome.CHANGED
        return apply(index)
    }
}

class AccountMutation(
    internal val path: String,
    internal val method: SiteHttpMethod = SiteHttpMethod.POST,
    internal val headers: Map<String, String> = emptyMap(),
    form: Map<String, String>? = null,
    json: JsonObject? = null,
    internal val accepted: (SiteHttpResponse) -> Boolean = { true },
) {
    init {
        require(method in setOf(SiteHttpMethod.POST, SiteHttpMethod.PUT, SiteHttpMethod.DELETE))
        require(form == null || json == null)
    }
    internal val body = (form?.let(::encodeForm) ?: json?.toString())?.toByteArray()
    internal val mime = when {
        form != null -> "application/x-www-form-urlencoded"
        json != null -> "application/json"
        else -> null
    }
}

class AccountChoice(val target: String, val title: String, val request: AccountMutation)
class AccountField(val key: String, val current: String, val status: String, val choices: List<AccountChoice>)

fun accountFlag(key: String, present: Boolean, add: String, remove: String, request: AccountMutation) =
    AccountField(key, present.toString(), if (present) "已$add" else "未$add",
        listOf(AccountChoice((!present).toString(), if (present) remove else add, request)))

class AccountSnapshot(val subject: String, val fields: List<AccountField>)

fun SiteHttpResponse.accountObject(): JsonObject? = try {
    Json.parseToJsonElement(bodyText()) as? JsonObject
} catch (_: IllegalArgumentException) {
    throw SiteException.ParseError("原站响应格式异常")
}

class AccountExchange internal constructor(
    val site: SiteId,
    private val store: SiteSessionStore,
    private val http: HttpClientAdapter,
    private val origin: String,
    private val epoch: Long,
    private val cookies: Boolean,
    private val allowed: suspend () -> Boolean,
) {
    fun invalid(): Nothing = throw SiteException.ParseError("无法核实原站账号或作品状态", site)

    suspend fun check() {
        currentCoroutineContext().ensureActive()
        if (!allowed() || !store.hasSession(site) || store.authEpoch(site) != epoch) {
            throw SiteException.Cancelled("账号或浏览模式已改变", site)
        }
    }

    suspend fun get(path: String, headers: Map<String, String> = emptyMap()): SiteHttpResponse =
        send(path, headers, null)

    suspend fun getObject(path: String, headers: Map<String, String>): JsonObject =
        get(path, headers).accountObject() ?: invalid()

    internal suspend fun submit(request: AccountMutation): Boolean =
        request.accepted(send(request.path, request.headers, request))

    private suspend fun execute(request: SiteHttpRequest) = try {
        http.execute(request)
    } catch (_: IOException) {
        throw SiteException.Network("原站连接中断", site)
    }

    private suspend fun send(path: String, headers: Map<String, String>, write: AccountMutation?): SiteHttpResponse {
        val url = origin + path
        val uri = UrlSanitizer.parseUriOrNull(url) ?: invalid()
        if (!path.startsWith("/") || path.startsWith("//") || uri.rawAuthority != URI(origin).rawAuthority ||
            uri.fragment != null || '\\' in uri.path || uri.path.split('/').any { it == "." || it == ".." }
        ) invalid()
        check()
        val response = withContext(AccountDispatchGuard(::check)) {
            execute(SiteHttpRequest(
                url = url, siteId = site, method = write?.method ?: SiteHttpMethod.GET,
                headers = headers, body = write?.body, contentType = write?.mime, kind = SiteRequestKind.API,
                timeoutMs = 10_000, allowRetry = false, allowCookies = cookies, allowCache = false,
                followRedirects = false, authEpoch = epoch,
            ))
        }
        check()
        if (response.finalUrl != url || response.fromCache || response.header("cf-mitigated").equals("challenge", true)) invalid()
        if (response.code == 401 && site != SiteId.EXHENTAI) store.rejectSession(site, epoch)
        if (!response.isSuccessful) throw SiteException.Network("原站未确认请求", site)
        return response
    }
}

// Keep only the reviewed state. A confirmation never retains a token, nonce, note or request body.
private data class Selection(val key: String, val from: String, val target: String, val title: String)

class AccountWriter(
    val site: SiteId,
    private val store: SiteSessionStore,
    private val http: HttpClientAdapter,
    private val origin: String,
    private val cookies: Boolean = false,
    private val supports: (MediaItem) -> Boolean,
    private val inspect: suspend AccountExchange.(MediaItem) -> AccountSnapshot,
) {
    init {
        val uri = URI(origin)
        require(uri.scheme == "https" && origin == "https://" + uri.host)
    }
    private val writing = Mutex()
    val sessionChanges get() = store.authEpochFlow(site)
    fun accepts(item: MediaItem) = item.siteId == site && supports(item)

    suspend fun open(item: MediaItem, allowed: suspend () -> Boolean): AccountReview = store.readAccount(site) { epoch ->
        val exchange = AccountExchange(site, store, http, origin, epoch, cookies, allowed)
        if (!accepts(item)) exchange.invalid()
        exchange.check()
        val state = exchange.inspect(item)
        val subject = state.subject
        val selections = state.fields.flatMap { field ->
            field.choices.filter { it.target != field.current }.map { Selection(field.key, field.current, it.target, it.title) }
        }
        if (subject.isBlank() || selections.isEmpty()) exchange.invalid()
        exchange.check()
        AccountReview(
            store.getUsername(site).orEmpty(), state.fields.joinToString(" · ") { it.status }, selections.map { it.title },
        ) { index ->
            if (!writing.tryLock()) return@AccountReview AccountOutcome.BUSY
            try {
                exchange.confirm(item, subject, selections[index])
            } finally {
                writing.unlock()
            }
        }
    }

    private suspend fun AccountExchange.confirm(item: MediaItem, subject: String, selection: Selection): AccountOutcome {
        check()
        suspend fun readField(): AccountField? {
            val snapshot = inspect(item)
            check()
            return snapshot.takeIf { it.subject == subject }?.fields?.singleOrNull { it.key == selection.key }
        }
        val field = readField() ?: return AccountOutcome.CHANGED
        if (field.current == selection.target) return AccountOutcome.ALREADY_SET
        if (field.current != selection.from) return AccountOutcome.CHANGED
        val edit = field.choices.singleOrNull { it.target == selection.target && it.title == selection.title }
            ?: return AccountOutcome.CHANGED
        val accepted = attempt { submit(edit.request) }
        check()
        val matched = attempt { readField()?.current == selection.target }
        check()
        return if (accepted && matched) AccountOutcome.VERIFIED else AccountOutcome.UNVERIFIED
    }

    private suspend fun attempt(block: suspend () -> Boolean): Boolean = try {
        block()
    } catch (error: SiteException) {
        if (error is SiteException.Cancelled || error is SiteException.AuthRequired) throw error
        false
    }
}
