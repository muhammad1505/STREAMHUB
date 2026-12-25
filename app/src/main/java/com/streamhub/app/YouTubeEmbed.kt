package com.streamhub.app

internal fun youTubeEmbedReferrer(): String =
    "https://${BuildConfig.APPLICATION_ID.lowercase()}/"

internal fun youTubeEmbedUrl(videoId: String): String =
    "https://www.youtube-nocookie.com/embed/$videoId?autoplay=1&playsinline=1&rel=0&hl=id"

internal fun youTubeEmbedHeaders(): Map<String, String> =
    mapOf("Referer" to youTubeEmbedReferrer())
