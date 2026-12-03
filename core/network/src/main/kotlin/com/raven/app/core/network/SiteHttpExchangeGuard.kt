package com.raven.app.core.network

import java.net.ProtocolException
import java.util.concurrent.atomic.AtomicBoolean
import okhttp3.Interceptor
import okhttp3.Response

internal class SiteExchangePermit {
    private val dispatched = AtomicBoolean()

    fun tryDispatch(): Boolean = dispatched.compareAndSet(false, true)
}

/** OkHttp can follow up on some HTTP responses even with connection retries disabled. */
internal object SiteSingleExchangeGuard : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val permit = chain.call().request().tag(SiteExchangePermit::class.java)
        if (permit?.tryDispatch() == false) throw ProtocolException("原站请求无法自动重发")
        return chain.proceed(chain.request())
    }
}

/** Stops redirects on an explicitly tagged request through the shared image client. */
object NoImageRedirects

internal object SiteImageRedirectGuard : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val response = chain.proceed(request)
        if (response.isRedirect && request.tag(NoImageRedirects::class.java) != null) {
            response.close()
            throw ProtocolException("原图地址发生了额外跳转")
        }
        return response
    }
}
