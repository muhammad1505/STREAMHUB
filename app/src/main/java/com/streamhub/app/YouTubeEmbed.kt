package com.streamhub.app

internal fun youTubeEmbedReferrer(): String =
    "https://${BuildConfig.APPLICATION_ID.lowercase()}/"

internal fun youTubeEmbedHtml(videoId: String): String {
    val embedUrl =
        "https://www.youtube-nocookie.com/embed/$videoId?autoplay=1&amp;playsinline=1&amp;rel=0&amp;hl=id"
    return """
        <!DOCTYPE html>
        <html lang="id">
        <head>
            <meta charset="utf-8">
            <meta name="viewport" content="width=device-width, initial-scale=1, maximum-scale=1, user-scalable=no">
            <meta name="referrer" content="strict-origin-when-cross-origin">
            <style>
                html, body { margin: 0; padding: 0; height: 100%; background: #000; overflow: hidden; }
                iframe { position: absolute; top: 0; left: 0; width: 100%; height: 100%; border: 0; }
            </style>
        </head>
        <body>
            <iframe src="$embedUrl" title="Pemutar video YouTube" allow="autoplay; encrypted-media; picture-in-picture; fullscreen" allowfullscreen referrerpolicy="strict-origin-when-cross-origin"></iframe>
        </body>
        </html>
    """.trimIndent()
}
