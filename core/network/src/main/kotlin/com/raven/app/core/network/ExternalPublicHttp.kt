package com.raven.app.core.network

import java.io.IOException
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** Opts an anonymous external GET or HEAD into Rust HTTPS. Zero keeps the body streaming without a native cap. */
class NativeExternalRead(val limit: Int = 0, val allowRange: Boolean = false)

/** Only opening the response uses [mapOpenFailure]. Readers retain their own stream and disk error handling. */
suspend inline fun <T> executeExternalPublicGet(
    client: OkHttpClient,
    request: Request,
    limit: Int = 0,
    allowRange: Boolean = false,
    mapOpenFailure: (IOException) -> IOException = { it },
    read: (Response) -> T,
): T {
    val tagged = request.newBuilder()
        .tag(NativeExternalRead::class.java, NativeExternalRead(limit, allowRange))
        .build()
    val response = try {
        client.newCall(tagged).awaitResponse()
    } catch (error: IOException) {
        throw mapOpenFailure(error)
    }
    return response.use(read)
}
