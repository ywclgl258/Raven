package com.raven.app.core.network

import coil3.annotation.ExperimentalCoilApi
import coil3.network.CacheStrategy
import coil3.network.NetworkHeaders
import coil3.network.NetworkRequest
import coil3.network.NetworkResponse
import coil3.request.Options

/**
 * Disk cache strategy that only persists `2xx` responses and ignores previously cached errors
 * (such as `404` or `410`) so a transient CDN failure never permanently poisons a cover entry.
 */
@OptIn(ExperimentalCoilApi::class)
object NoFailureCacheStrategy : CacheStrategy {

    private const val HTTP_NOT_MODIFIED = 304

    override suspend fun read(
        cacheResponse: NetworkResponse,
        networkRequest: NetworkRequest,
        options: Options,
    ): CacheStrategy.ReadResult = if (isCacheableSuccess(cacheResponse.code)) {
        CacheStrategy.ReadResult(cacheResponse)
    } else {
        CacheStrategy.ReadResult(networkRequest)
    }

    override suspend fun write(
        cacheResponse: NetworkResponse?,
        networkRequest: NetworkRequest,
        networkResponse: NetworkResponse,
        options: Options,
    ): CacheStrategy.WriteResult = when {
        networkResponse.code == HTTP_NOT_MODIFIED &&
            cacheResponse != null &&
            isCacheableSuccess(cacheResponse.code) ->
            CacheStrategy.WriteResult(mergeNotModified(cacheResponse, networkResponse))
        isCacheableSuccess(networkResponse.code) ->
            CacheStrategy.WriteResult(networkResponse)
        else ->
            CacheStrategy.WriteResult.DISABLED
    }

    internal fun isCacheableSuccess(code: Int): Boolean = code in 200 until 300

    internal fun mergeNotModified(
        cacheResponse: NetworkResponse,
        networkResponse: NetworkResponse,
    ): NetworkResponse {
        val merged = NetworkHeaders.Builder().apply {
            cacheResponse.headers.asMap().forEach { (key, values) ->
                values.forEach { add(key, it) }
            }
            networkResponse.headers.asMap().forEach { (key, values) ->
                set(key, values)
            }
        }.build()
        return networkResponse.copy(headers = merged, body = null)
    }
}
