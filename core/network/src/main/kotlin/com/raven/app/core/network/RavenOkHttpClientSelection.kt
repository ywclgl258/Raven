package com.raven.app.core.network

import okhttp3.OkHttpClient

/** The planner can only address prebuilt clients. Unknown routes fail before a network call. */
internal fun RavenOkHttpClientVariants.routes(): Map<String, OkHttpClient> = mapOf(
    "page" to pageClient,
    "pageNoRetry" to pageNoRetryClient,
    "pageNoRedirect" to pageNoRedirectClient,
    "pageNoCookie" to pageNoCookieClient,
    "pageNoCookieNoRetry" to pageNoCookieNoRetryClient,
    "pageNoCookieNoRedirect" to pageNoCookieNoRedirectClient,
    "api" to apiClient,
    "apiNoRetry" to apiNoRetryClient,
    "apiNoRedirect" to apiNoRedirectClient,
    "apiNoCookie" to apiNoCookieClient,
    "apiNoCookieNoRetry" to apiNoCookieNoRetryClient,
    "apiNoCookieNoRedirect" to apiNoCookieNoRedirectClient,
    "media" to mediaClient,
    "mediaNoRetry" to mediaNoRetryClient,
    "mediaNoCookieNoRetry" to mediaNoCookieNoRetryClient,
    "mediaNoRedirect" to mediaNoRedirectClient,
    "mediaNoCookie" to mediaNoCookieClient,
    "mediaNoCookieNoRedirect" to mediaNoCookieNoRedirectClient,
    "image" to imageClient,
    "imageNoRetry" to imageNoRetryClient,
    "imageNoRedirect" to imageNoRedirectClient,
    "probe" to probeClient,
    "probeFollowRedirects" to probeFollowRedirectsClient,
)
