package net.finomen.gastag

internal expect fun logWarning(tag: String, message: String, error: Throwable? = null)

internal expect fun today(): String
