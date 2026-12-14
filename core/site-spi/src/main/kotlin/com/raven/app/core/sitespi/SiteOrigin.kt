package com.raven.app.core.sitespi

import com.raven.app.core.model.SiteDescriptor
import java.net.URI

/** Signed origins are literal labels, not the legacy implicit www/subdomain grants. */
fun SiteDescriptor.ownsSignedHost(host: String, media: Boolean): Boolean =
    host in allHosts || host in networkProfile.apiHosts || media && host in networkProfile.mediaDomains

fun SiteDescriptor.requireSignedUrl(url: String, media: Boolean = false) {
    val uri = URI.create(url)
    val host = requireNotNull(uri.host)
    require(uri.scheme == "https" && uri.rawAuthority == host && ownsSignedHost(host, media))
}

private val forbiddenSuffixes = setOf("localhost", "local", "internal", "lan", "onion")

fun validatedOriginHost(origin: String): String {
    val uri = URI.create(origin)
    val host = requireNotNull(uri.host)
    require(uri.scheme == "https" && uri.rawAuthority == host)
    require(uri.rawPath.isEmpty() || uri.rawPath == "/")
    require(uri.rawQuery == null && uri.rawFragment == null && host.length <= 253)
    val labels = host.split('.')
    require(labels.size >= 2 && labels.all(::isDnsLabel))
    val tld = labels.last()
    require(tld.all { it in 'a'..'z' } && tld !in forbiddenSuffixes)
    return host
}

private fun isDnsLabel(label: String): Boolean =
    label.length in 1..63 && label.first() != '-' && label.last() != '-' &&
        label.all { it in 'a'..'z' || it in '0'..'9' || it == '-' }
