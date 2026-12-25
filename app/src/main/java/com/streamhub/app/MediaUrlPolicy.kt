package com.streamhub.app

internal fun isAllowedHttpsMediaUrl(url: String): Boolean {
    val trimmed = url.trim()
    return trimmed.startsWith("https://") && trimmed.length > "https://".length
}
