package com.raven.app.core.common

private val bracketedWorkNote = Regex("""\[[^\[\]]*\]|\([^()]*\)|【[^【】]*】|（[^（）]*）""")
private val whitespace = Regex("\\s+")

fun crossSiteWorkQuery(title: String): String =
    RustParsers.parseText(11, title) { text() }
        ?: bracketedWorkNote.replace(title, " ").replace(whitespace, " ").trim().ifEmpty { title.trim() }
