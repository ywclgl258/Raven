package com.raven.app

import com.raven.app.core.model.SiteException
import com.raven.app.core.security.SessionVault
import com.raven.app.core.sitespi.AuthProvider
import com.raven.app.core.sitespi.AuthState
import com.raven.app.core.sitespi.SiteLoginResult
import com.raven.app.core.sitespi.SitePlugin
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json

internal class SiteWorkerAuth(
    private val host: SitePlugin,
    private val sessions: SessionVault,
    private val login: suspend (SiteLoginInput) -> String,
) : AuthProvider by host.authProvider {
    override suspend fun loginWithCredentials(username: String, password: String): AuthState {
        val id = host.id
        if (sessions.getChallengeSession(id) != null) return host.authProvider.loginWithCredentials(username, password)
        if (username.isBlank() || password.isEmpty()) throw SiteException.AuthRequired("请输入账号和密码", id)
        val epoch = sessions.authEpoch(id)
        val candidate = try {
            val input = SiteLoginInput(username, password, credentialEndpoints)
            val reply = login(input)
            require(input.marker !in reply && reply.length <= 64 * 1024)
            Json.decodeFromString<SiteLoginResult>(reply).also(::validate)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: SiteException) {
            throw error
        } catch (error: Exception) {
            // Never replay credential submissions or expose the worker's raw reply in diagnostics.
            throw SiteException.ParseError("站点登录失败（${error.javaClass.simpleName}）", id)
        }
        if (sessions.authEpoch(id) != epoch) throw SiteException.Cancelled(siteId = id)
        val verified = host.authProvider.exchangeCredential(candidate)
        if (!sessions.commitSiteLogin(id, epoch, verified)) throw SiteException.Cancelled(siteId = id)
        return host.authProvider.currentAuthState()
    }

    private fun validate(result: SiteLoginResult) {
        require(result.cookies.isNotEmpty() || !result.bearerToken.isNullOrBlank())
        require(result.bearerToken.orEmpty().all { it.code in 33..126 })
        require(result.username.orEmpty().none(Char::isISOControl))
        result.cookies.forEach { (key, value) ->
            require(key.isNotEmpty() && key.all { it.isLetterOrDigit() || it in "_-." })
            require(value.all { it.code in 33..126 && it != ';' })
        }
        require(result.secrets.keys.all { it in ACCOUNT_KEYS })
    }

    private companion object {
        val ACCOUNT_KEYS = setOf(
            "copy_device_id", "copy_pseudo_id", "recommender_uuid", "r34v_logged_in",
            "hanime_session_ok", "hanime_user_id", "hanime_account_email",
        )
    }
}
