package com.familyarchive.core.auth

/** `https://host[/]` or `https://host/api/v1[/]` → `https://host/api/v1/` (the Retrofit base URL). */
fun normalizeServerUrl(input: String): String {
    val trimmed = input.trim().trimEnd('/')
    val withApi = if (trimmed.endsWith("/api/v1")) trimmed else "$trimmed/api/v1"
    return "$withApi/"
}
