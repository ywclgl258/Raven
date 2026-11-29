package com.raven.app.core.common

private val bracketedWorkNote = Regex("""\[[^\[\]]*\]|\([^()]*\)|【[^【】]*】|（[^（）]*）""")
private val whitespace = Regex("\\s+")

fun crossSiteWorkQuery(title: String): String = bracketedWorkNote.replace(title, " ")
    .replace(whitespace, " ")
    .trim()
    .ifEmpty { title.trim() }
