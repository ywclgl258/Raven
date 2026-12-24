package com.raven.app.sites.video

import org.jsoup.Jsoup
import org.jsoup.nodes.Document

internal val VideoHtmlPage.document: Document
    get() = Jsoup.parse(html, location)
