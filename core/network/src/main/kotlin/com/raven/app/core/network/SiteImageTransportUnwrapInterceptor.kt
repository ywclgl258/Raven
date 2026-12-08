package com.raven.app.core.network

import com.raven.app.core.sitespi.SiteRegistry
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody

/**
 * Transparently unwraps encrypted image responses (e.g., Manwa2 AES-CBC CDN images)
 * via [com.raven.app.core.sitespi.MediaTransportHook] for both Coil cover loads and
 * gallery reader downloads, without hard-coding any site ID.
 */
internal class SiteImageTransportUnwrapInterceptor(
    private val siteRegistryProvider: () -> SiteRegistry,
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val response = chain.proceed(request)
        if (!request.method.equals("GET", ignoreCase = true) || !response.isSuccessful) {
            return response
        }

        val urlString = request.url.toString()
        val registry = siteRegistryProvider()
        val tag = request.tag(SiteRequestTag::class.java)
        val plugin = tag?.siteId?.let { registry.get(it) }
            ?: registry.findForMediaHost(request.url.host)
            ?: return response

        val hook = plugin.mediaTransportHook
        if (!hook.requiresFullResponseUnwrap(urlString)) {
            return response
        }

        val body = response.body
        val contentLength = body.contentLength()
        if (contentLength > MAX_IMAGE_UNWRAP_BYTES) {
            return response
        }
        val originalContentType = body.contentType()
        val rawBytes = readBoundedBytes(body, MAX_IMAGE_UNWRAP_BYTES)

        val unwrapped = hook.unwrapMediaBytes(urlString, rawBytes)
        return if (unwrapped != null) {
            val resolvedType = unwrapped.contentType.toMediaTypeOrNull() ?: originalContentType
            response.newBuilder()
                .removeHeader("Content-Length")
                .removeHeader("Content-Encoding")
                .header("Content-Type", unwrapped.contentType)
                .body(unwrapped.bytes.toResponseBody(resolvedType))
                .build()
        } else {
            response.newBuilder()
                .body(rawBytes.toResponseBody(originalContentType))
                .build()
        }
    }

    companion object {
        private const val MAX_IMAGE_UNWRAP_BYTES: Long = 32L * 1024L * 1024L
    }
}
