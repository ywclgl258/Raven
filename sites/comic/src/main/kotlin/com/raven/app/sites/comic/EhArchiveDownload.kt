package com.raven.app.sites.comic

import com.raven.app.core.common.UrlSanitizer
import org.jsoup.nodes.Document

/** Accepts only an advertised archive for this gallery and opens its confirmation URL. */
internal fun parseEhArchiveDownloadUrl(document: Document, canonicalGalleryUrl: String): String? {
    val gallery = UrlSanitizer.parseUriOrNull(canonicalGalleryUrl) ?: return null
    val match = EhSharedEngine.GALLERY_PATH_REGEX.matchEntire(gallery.rawPath ?: return null) ?: return null
    val (gid, galleryToken) = match.destructured
    val galleryHost = gallery.host?.lowercase() ?: return null
    val expectedHost = galleryHost.removePrefix("www.")
    for (anchor in document.select("a[href*=archiver.php], a[onclick*=archiver.php]")) {
        val href = anchor.attr("href")
        val popup = archivePopup.find(anchor.attr("onclick")) ?: archivePopup.find(href)
        val advertised = listOfNotNull(href.takeIf { it.isNotBlank() }, popup?.groupValues?.get(2))
        if (advertised.any { raw -> isGalleryArchive(raw, canonicalGalleryUrl, expectedHost, gid, galleryToken) }) {
            return "https://$galleryHost/archiver.php?gid=$gid&token=$galleryToken"
        }
    }
    return null
}

private fun isGalleryArchive(raw: String, galleryUrl: String, expectedHost: String, gid: String, galleryToken: String): Boolean {
    val absolute = UrlSanitizer.resolveRelative(galleryUrl, raw) ?: return false
    val uri = UrlSanitizer.parseUriOrNull(absolute) ?: return false
    if (!uri.scheme.equals("https", ignoreCase = true) || uri.host?.lowercase()?.removePrefix("www.") != expectedHost ||
        (uri.port != -1 && uri.port != 443) || uri.rawPath != "/archiver.php"
    ) return false
    val params = uri.rawQuery?.split('&') ?: return false
    return params.singleOrNull { it.startsWith("gid=") } == "gid=$gid" &&
        params.singleOrNull { it.startsWith("token=") } == "token=$galleryToken"
}

private val archivePopup = Regex("""(?i)\bpopup\s*\(\s*(['"])([^'"\s]+)\1""")
