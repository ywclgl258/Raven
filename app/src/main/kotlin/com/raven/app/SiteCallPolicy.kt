package com.raven.app

import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.CommentCommand
import com.raven.app.core.sitespi.CopyAppProtocol
import com.raven.app.core.sitespi.CopyCommentFeed
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.PublicVideoIndex
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.SiteWire
import com.raven.app.core.sitespi.WorkDeclaration
import java.io.EOFException
import java.net.URI
import java.util.UUID
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

private const val JSON = "application/json"
private const val FORM = "application/x-www-form-urlencoded"

internal class SiteLoginInput(username: String, private val password: String, val endpoints: Set<String>) {
    private val user = username.trim()
    val marker = UUID.randomUUID().toString()
    val payload = Json.encodeToString(mapOf("username" to username, "password" to marker))

    init {
        require(username.isNotBlank() && password.isNotEmpty() && endpoints.isNotEmpty())
    }

    fun fill(type: String, body: String): String {
        if (type == JSON) {
            val fields = Json.parseToJsonElement(body).jsonObject
            require(listOfNotNull(fields["user"], fields["name"], fields["email"]) == listOf(JsonPrimitive(user)))
            require(fields["password"] == JsonPrimitive(marker))
            return JsonObject(fields + ("password" to JsonPrimitive(password))).toString()
        }
        val fields = body.split('&')
        val names = fields.map { it.substringBefore('=') }
        require(names.all { it.isNotEmpty() && it.all { ch -> ch.isLetterOrDigit() || ch == '_' } })
        require(names.distinct().size == names.size)
        val account = fields.single { it.startsWith("username=") || it.startsWith("email=") }
        require(account.substringAfter('=') == HtmlUrlCleaner.encodeQueryParam(user))
        val key = fields.single { it.startsWith("pass=") || it.startsWith("password=") }
        val salt = fields.singleOrNull { it.startsWith("salt=") }?.substringAfter('=')?.toInt()
        fun encode(value: String): String = HtmlUrlCleaner.encodeQueryParam(
            if (salt == null) value else CopyAppProtocol.encodeLoginPassword(value, salt),
        )
        require(key.substringAfter('=') == encode(marker))
        return fields.joinToString("&") { if (it == key) key.substringBefore('=') + "=" + encode(password) else it }
    }
}

/** The trusted base already attempted this index. Retrying it cannot recover an isolated parser. */
internal class IndexFailure(val error: SiteException) : Exception(error)

/** Rebuild each request from host policy. No worker-supplied session scope, epoch, redirects or retries. */
internal class SiteCallPolicy(
    private val site: SiteDescriptor,
    private val accountEpoch: Long? = null,
    private val login: SiteLoginInput? = null,
    private val handle: String? = null,
    private val signedOrigins: Boolean = false,
    operation: String = "",
    index: PublicVideoIndex? = null,
    payload: String = "",
) {
    private val interaction = if (operation == WorkDeclaration.INTERACT) {
        require(login == null && !signedOrigins && site.id.isLive)
        Json.decodeFromString<CommentCommand>(payload)
    } else null
    private data class CallPlan(
        val requestLimit: Int,
        val timeoutMs: Long,
        val useIndex: Boolean,
        val anonymousVideo: Boolean,
    )

    private val plan = checkNotNull(RustParsers.request(875, {
        text("OPEN")
        text(operation)
        flag(site.id.isLive)
        flag(signedOrigins)
        flag(login != null)
        flag(handle != null)
        flag(index?.request?.siteId == site.id)
    }) { CallPlan(int(), int().toLong(), flag(), flag()) }) { "Rust site call budget unavailable" }
    private val publicIndex = if (plan.useIndex) requireNotNull(index) else null
    val timeoutMs get() = plan.timeoutMs
    var networkFailure: IndexFailure? = null
        private set

    val requestLimit get() = plan.requestLimit
    private var remaining = requestLimit

    suspend fun execute(http: HttpClientAdapter, authorized: SiteHttpRequest): SiteHttpResponse {
        require(remaining > 0)
        remaining--
        if (publicIndex == null || authorized != publicIndex.request) {
            return try {
                http.execute(authorized)
            } catch (error: SiteException.Network) {
                if (!canRecover(authorized, error)) throw error
                currentCoroutineContext().ensureActive()
                remaining--
                http.execute(authorized)
            }
        }
        networkFailure?.let { throw it }
        return try {
            publicIndex.snapshot()
        } catch (error: SiteException.Network) {
            // Return transport failure to the parser; only it knows whether an HTML fallback exists.
            networkFailure = IndexFailure(error)
            SiteHttpResponse(0, authorized.url)
        } catch (error: SiteException) {
            throw IndexFailure(error)
        }
    }

    private fun canRecover(request: SiteHttpRequest, error: SiteException.Network): Boolean {
        val retry = RustParsers.request(875, {
            text("RETRY")
            flag(plan.anonymousVideo)
            int(requestLimit - remaining)
            flag(request.method == SiteHttpMethod.GET)
            flag(request.kind == SiteRequestKind.PAGE)
            flag(request.allowCookies)
            flag(request.sessionScope == RequestSessionScope.ISOLATED)
            flag(request.rangeHeader != null)
            flag(request.headers.keys.any { it.equals("Authorization", true) })
            flag(generateSequence<Throwable>(error) { it.cause }.take(6).any { it is EOFException })
        }) { flag() }
        if (retry == null) {
            RavenLog.w("SiteWorker", "Rust site retry policy unavailable, preserving network failure")
            throw error
        }
        return retry
    }

    private val loginHosts = login?.endpoints?.map { URI.create(it).host }.orEmpty()

    fun authorize(request: SiteHttpRequest): SiteHttpRequest {
        require(request.siteId == null || request.siteId == site.id)
        require(login == null || site.id.isLive && login.marker !in request.url && URI.create(request.url).host in loginHosts)
        val base = publicSiteRequest(site, request.kind.name, request.url, signedOrigins)
        if (request == publicIndex?.request) return publicIndex.request
        val post = request.method == SiteHttpMethod.POST
        require(!signedOrigins || (!post && login == null && accountEpoch == null && handle == null))
        require(post || request.method == SiteHttpMethod.GET && request.body == null)
        val headers = headers(request)
        val range = request.rangeHeader?.also { require(!post && it.matches(RANGE)) }
        val authorized = checkNotNull(RustParsers.request(875, {
            text("REQUEST")
            flag(post)
            flag(login != null)
            flag(site.id.isLive)
            flag(accountEpoch != null)
            flag(request.sessionScope == RequestSessionScope.SITE)
            flag(request.allowCookies)
            long(request.timeoutMs ?: 0L)
        }) {
            val useSession = flag()
            val timeout = int().toLong()
            base.copy(
                headers = headers,
                rangeHeader = range,
                timeoutMs = timeout.takeUnless { it == 0L },
                sessionScope = if (useSession) RequestSessionScope.SITE else RequestSessionScope.ISOLATED,
                allowCookies = useSession,
                authEpoch = accountEpoch,
            )
        }) { "Rust site request policy unavailable" }
        return if (post) authorizePost(request, authorized) else authorized
    }

    private fun authorizePost(request: SiteHttpRequest, authorized: SiteHttpRequest): SiteHttpRequest {
        require(site.id.isLive && (login == null || request.url in login.endpoints))
        val type = (request.contentType ?: request.headers.entries.single { it.key.equals("Content-Type", true) }.value)
            .substringBefore(';').trim().lowercase()
        require(type == JSON || type == FORM)
        val body = requireNotNull(request.body).decodeToString(throwOnInvalidSequence = true)
        val data = (login?.fill(type, body) ?: body).encodeToByteArray()
        require(data.size in 1..SiteWire.MAX_POST)
        val submit = authorized.copy(method = SiteHttpMethod.POST, contentType = type, body = data)
        val command = interaction ?: return submit
        val feed = CopyCommentFeed.forCommand(site.id, command) ?: return submit
        require(!handle.isNullOrBlank() && accountEpoch != null)
        require(request.headers.entries.single { it.key.equals("Authorization", true) }.value == "Token $handle")
        require(type == FORM && request.kind == SiteRequestKind.API)
        require(request.url == feed.postUrl(URI.create(request.url).host) && body == feed.postBody(command))
        return submit.copy(sessionScope = RequestSessionScope.SITE)
    }

    private fun headers(request: SiteHttpRequest): Map<String, String> {
        require(request.headers.size <= 32)
        return request.headers.filter { (name, value) ->
            require(value.length <= 8192 && value.none(Char::isISOControl))
            val key = name.lowercase()
            if (key == "authorization") {
                require(handle != null && (value == "Bearer $handle" || value == "Token $handle"))
                return@filter false
            }
            require(key in SAFE_HEADERS || !signedOrigins && site.id.isLive && key in API_HEADERS || login != null && key == "cookie")
            if (key == "origin" || key == "referer" && !(!signedOrigins && site.id.isLive && value.startsWith("com.copymanga.app-"))) {
                publicSiteRequest(site, request.kind.name, value, signedOrigins)
            }
            key != "content-type"
        }
    }

    private companion object {
        val RANGE = Regex("""bytes=\d+-\d+""")
        val SAFE_HEADERS = setOf("accept", "accept-language", "user-agent", "referer", "origin", "content-type")
        val API_HEADERS = setOf(
            "x-requested-with", "x-site", "x-version", "source", "version", "versioncode", "platform",
            "region", "webp", "device", "deviceinfo", "pseudoid", "umstring", "dt", "x-auth-timestamp", "x-auth-signature",
        )
    }
}
