package com.raven.app.sites.gallery

import org.jsoup.Jsoup
import org.jsoup.nodes.Document

internal fun GalleryHttpPage.document(): Document = Jsoup.parse(html, location)
