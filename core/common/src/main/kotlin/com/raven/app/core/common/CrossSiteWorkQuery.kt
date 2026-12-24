package com.raven.app.core.common

fun crossSiteWorkQuery(title: String): String {
    if (title.isEmpty()) return ""
    return checkNotNull(RustParsers.parseText(11, title) { text() }) {
        "Rust cross-site work query parser (op 11) unavailable"
    }
}
