package com.raven.app.sites.comic

import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.AuthMode
import com.raven.app.core.sitespi.AuthProvider
import com.raven.app.core.sitespi.AuthState
import com.raven.app.core.sitespi.SiteHttpRequest
import java.security.SecureRandom
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.jsonObject
import com.raven.app.core.sitespi.safeString
import com.raven.app.core.sitespi.safeInt
import com.raven.app.core.sitespi.safeObject

internal fun relamanhuaAuthProvider(plugin: RelamanhuaSitePlugin): AuthProvider = object : AuthProvider {
    override val credentialEndpoints get() = CopyHotApiSupport.HOTMANGA_API_HOSTS.map { "https://$it/api/v3/login" }.toSet()
    override val mode: AuthMode = AuthMode.JwtBearer
    override val requiresAuthGate: Boolean = false

    override suspend fun loginWithCredentials(username: String, password: String): AuthState {
        val cleanUser = username.trim()
        if (cleanUser.isBlank() || password.isEmpty()) {
            throw SiteException.AuthRequired("请输入热辣漫画账号与密码", siteId = SiteId.RELAMANHUA)
        }
        val store = plugin.sessionStore
            ?: throw SiteException.Unsupported("当前环境不支持保存热辣漫画登录态", siteId = SiteId.RELAMANHUA)

        val salt = SecureRandom().nextInt(9000) + 1000
        val encodedPassword = CopyHotApiSupport.encodeLoginPassword(password, salt)
        val preferredHost = plugin.apiRouter.activeHost(
            plugin.httpClient.currentRouteKey(
                listOf("https://${CopyHotApiSupport.HOTMANGA_API_HOSTS.first()}/api/v3/comics"),
            ),
        )
        val hosts = buildList {
            if (preferredHost in CopyHotApiSupport.HOTMANGA_API_HOSTS) add(preferredHost)
            CopyHotApiSupport.HOTMANGA_API_HOSTS.forEach { if (it !in this) add(it) }
        }
        var response: com.raven.app.core.sitespi.SiteHttpResponse? = null
        var lastFailure: SiteException? = null
        for (host in hosts) {
            val attempt = try {
                plugin.httpClient.postForm(
                    url = "https://$host/api/v3/login",
                    fields = mapOf(
                        "username" to cleanUser,
                        "password" to encodedPassword,
                        "salt" to salt.toString(),
                        "source" to "Official",
                        "version" to "2.2.0",
                        "platform" to "3",
                    ),
                    siteId = SiteId.RELAMANHUA,
                    headers = CopyHotApiSupport.buildHotmangaHeaders(),
                    followRedirects = false,
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (se: SiteException) {
                lastFailure = se
                if (se is SiteException.Network || se is SiteException.TlsError || se is SiteException.RateLimited) {
                    continue
                }
                throw se
            } catch (e: Exception) {
                lastFailure = SiteException.Network(
                    message = "热辣漫画登录请求失败：${e.message ?: "未知错误"}",
                    siteId = SiteId.RELAMANHUA,
                    cause = e,
                )
                continue
            }
            response = attempt
            break
        }
        val finalResponse = response
            ?: throw (lastFailure ?: SiteException.Network("热辣漫画登录请求失败", siteId = SiteId.RELAMANHUA))
        finalResponse.throwIfNotSuccessful(SiteId.RELAMANHUA, plugin.descriptor.displayName)
        val root = runCatching { plugin.json.parseToJsonElement(finalResponse.bodyText()).jsonObject }.getOrNull()
            ?: throw SiteException.ParseError("热辣漫画登录响应格式异常", siteId = SiteId.RELAMANHUA)
        val code = root.safeInt("code") ?: 200
        CopyHotApiSupport.parseApiErrorOrNull(code, root.safeString("message"), SiteId.RELAMANHUA)?.let { throw it }

        val results = root.safeObject("results")
            ?: throw SiteException.ParseError("热辣漫画登录结果为空", siteId = SiteId.RELAMANHUA)
        val token = results.safeString("token").takeIf { it.isNotBlank() }
            ?: throw SiteException.AuthRequired("热辣漫画未返回有效登录令牌", siteId = SiteId.RELAMANHUA)
        val resolvedName = results.safeString("nickname")
            .ifBlank { results.safeString("username") }
            .ifBlank { cleanUser }
        store.saveBearerToken(SiteId.RELAMANHUA, token, resolvedName)
        return AuthState(
            isAuthenticated = true,
            username = resolvedName,
            epoch = store.authEpoch(SiteId.RELAMANHUA),
        )
    }

    override suspend fun logout() {
        val token = plugin.sessionStore?.getBearerToken(SiteId.RELAMANHUA)
        if (!token.isNullOrBlank()) {
            plugin.httpClient.logoutCopyAccount(SiteId.RELAMANHUA, CopyHotApiSupport.HOTMANGA_API_HOSTS) {
                CopyHotApiSupport.buildHotmangaHeaders(token)
            }
        }
        plugin.sessionStore?.clearSite(SiteId.RELAMANHUA)
    }

    override suspend fun currentAuthState(): AuthState {
        val store = plugin.sessionStore ?: return AuthState(isAuthenticated = false)
        val token = store.getBearerToken(SiteId.RELAMANHUA)
        return AuthState(
            isAuthenticated = !token.isNullOrBlank(),
            username = store.getUsername(SiteId.RELAMANHUA),
            epoch = store.authEpoch(SiteId.RELAMANHUA),
        )
    }

    override fun decorateRequestHeaders(request: SiteHttpRequest, host: String): Map<String, String> =
        CopyHotApiSupport.accountHeaders(
            plugin.sessionStore, SiteId.RELAMANHUA, request.authEpoch,
            isPinnedHost = CopyHotApiSupport.isPinnedApiHost(host, CopyHotApiSupport.HOTMANGA_API_HOSTS),
            switchedMessage = "热辣漫画会话已切换",
        )
}
