package com.streamhub.app

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class YoutubeVideo(
    val id: String,
    val title: String,
    val channel: String,
    val views: String,
    val published: String,
    val duration: String,
    val durationSeconds: Long = -1L,
    val channelAvatarUrl: String = "",
) {
    val thumbnailUrl: String
        get() = "https://i.ytimg.com/vi/$id/mqdefault.jpg"
}

internal object YouTubeBrowser {
    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    private const val MAX_CACHED_FEEDS = 8
    private val feedCache = LinkedHashMap<String, List<YoutubeVideo>>()

    fun search(query: String): List<YoutubeVideo> {
        synchronized(feedCache) {
            feedCache[query]?.let { return it }
        }
        val encoded = URLEncoder.encode(query, "UTF-8")
        val url = URL("https://m.youtube.com/results?search_query=$encoded&hl=id&gl=ID")
        val connection = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 15_000
            requestMethod = "GET"
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept-Language", "id-ID,id;q=0.9,en;q=0.8")
            setRequestProperty(
                "Accept",
                "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
            )
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("YouTube HTTP $code")
            val html = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val videos = parseSearchHtml(html)
            if (videos.isNotEmpty()) {
                synchronized(feedCache) {
                    if (feedCache.size >= MAX_CACHED_FEEDS) {
                        feedCache.keys.firstOrNull()?.let { feedCache.remove(it) }
                    }
                    feedCache[query] = videos
                }
            }
            return videos
        } finally {
            connection.disconnect()
        }
    }

    fun invalidate(query: String) {
        synchronized(feedCache) {
            feedCache.remove(query)
        }
    }
}

private const val MAX_VIDEO_RESULTS = 30
private val VideoIdPattern = Regex("[A-Za-z0-9_-]{11}")
private val WhitespacePattern = Regex("\\s+")

internal fun parseSearchHtml(html: String): List<YoutubeVideo> {
    val jsonText = extractInitialDataJson(html) ?: return emptyList()
    return try {
        val root = JSONObject(jsonText)
        val videos = ArrayList<YoutubeVideo>()
        collectVideos(root, videos, HashSet(), MAX_VIDEO_RESULTS)
        videos
    } catch (error: Exception) {
        AppLog.warn("feed", "gagal membaca data pencarian YouTube", error)
        emptyList()
    }
}

private fun extractInitialDataJson(html: String): String? {
    var searchFrom = 0
    while (true) {
        val markerIndex = html.indexOf("ytInitialData", searchFrom)
        if (markerIndex < 0) return null
        var index = markerIndex + "ytInitialData".length
        while (index < html.length && html[index].isWhitespace()) index++
        if (index < html.length && html[index] == '=') {
            index++
            while (index < html.length && html[index].isWhitespace()) index++
            if (index < html.length) {
                when (html[index]) {
                    '\'' -> {
                        val decoded = readJsSingleQuoted(html, index + 1)
                        if (decoded != null) return decoded
                    }
                    '{' -> {
                        val end = findMatchingBrace(html, index)
                        if (end > index) return html.substring(index, end + 1)
                    }
                }
            }
        }
        searchFrom = markerIndex + "ytInitialData".length
    }
}

private fun readJsSingleQuoted(text: String, start: Int): String? {
    val output = StringBuilder()
    var index = start
    while (index < text.length) {
        val char = text[index]
        if (char == '\'') return output.toString()
        if (char != '\\') {
            output.append(char)
            index++
            continue
        }
        index++
        if (index >= text.length) return null
        when (val escaped = text[index]) {
            'x' -> {
                if (index + 2 >= text.length) return null
                val code = text.substring(index + 1, index + 3).toIntOrNull(16) ?: return null
                output.append(code.toChar())
                index += 3
            }
            'u' -> {
                if (index + 4 >= text.length) return null
                val code = text.substring(index + 1, index + 5).toIntOrNull(16) ?: return null
                output.append(code.toChar())
                index += 5
            }
            'n' -> {
                output.append('\n')
                index++
            }
            'r' -> {
                output.append('\r')
                index++
            }
            't' -> {
                output.append('\t')
                index++
            }
            'b' -> {
                output.append('\b')
                index++
            }
            'f' -> {
                output.append('\u000C')
                index++
            }
            'v' -> {
                output.append('\u000B')
                index++
            }
            '0' -> {
                output.append('\u0000')
                index++
            }
            '\'' -> {
                output.append('\'')
                index++
            }
            '"' -> {
                output.append('"')
                index++
            }
            '\\' -> {
                output.append('\\')
                index++
            }
            '/' -> {
                output.append('/')
                index++
            }
            '\n' -> index++
            '\r' -> {
                index++
                if (index < text.length && text[index] == '\n') index++
            }
            else -> {
                output.append(escaped)
                index++
            }
        }
    }
    return null
}

private fun findMatchingBrace(text: String, start: Int): Int {
    var depth = 0
    var inString = false
    var escaped = false
    for (index in start until text.length) {
        val char = text[index]
        if (inString) {
            when {
                escaped -> escaped = false
                char == '\\' -> escaped = true
                char == '"' -> inString = false
            }
        } else {
            when (char) {
                '"' -> inString = true
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return index
                }
            }
        }
    }
    return -1
}

private fun collectVideos(
    value: Any?,
    output: MutableList<YoutubeVideo>,
    seen: MutableSet<String>,
    limit: Int,
) {
    if (output.size >= limit) return
    when (value) {
        is JSONObject -> {
            val keys = value.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val child = value.opt(key)
                if (key == "videoWithContextRenderer" || key == "videoRenderer") {
                    val videoObject = child as? JSONObject
                    if (videoObject != null) {
                        parseVideo(videoObject)?.let { video ->
                            if (seen.add(video.id)) output.add(video)
                        }
                    }
                }
                if (output.size >= limit) return
                collectVideos(child, output, seen, limit)
                if (output.size >= limit) return
            }
        }
        is JSONArray -> {
            for (index in 0 until value.length()) {
                collectVideos(value.opt(index), output, seen, limit)
                if (output.size >= limit) return
            }
        }
    }
}

private fun parseVideo(obj: JSONObject): YoutubeVideo? {
    var id = obj.optString("videoId")
    if (id.isBlank()) {
        id = obj.optJSONObject("navigationEndpoint")
            ?.optJSONObject("watchEndpoint")
            ?.optString("videoId")
            .orEmpty()
    }
    if (!VideoIdPattern.matches(id)) return null

    val title = cleanText(
        extractText(obj.opt("headline")).ifBlank { extractText(obj.opt("title")) },
    )
    if (title.isBlank()) return null

    val channel = cleanText(
        extractText(obj.opt("shortBylineText"))
            .ifBlank { extractText(obj.opt("ownerText")) }
            .ifBlank { extractText(obj.opt("longBylineText")) },
    )
    val views = cleanText(
        extractText(obj.opt("shortViewCountText"))
            .ifBlank { extractText(obj.opt("viewCountText")) },
    )
    val published = cleanText(extractText(obj.opt("publishedTimeText")))
    val duration = cleanText(extractText(obj.opt("lengthText")))

    return YoutubeVideo(
        id = id,
        title = title,
        channel = channel,
        views = views,
        published = published,
        duration = duration,
    )
}

private fun extractText(value: Any?): String = when (value) {
    is JSONObject -> {
        val simple = value.optString("simpleText")
        if (simple.isNotEmpty()) simple else extractRuns(value.optJSONArray("runs"))
    }
    is JSONArray -> extractRuns(value)
    is String -> value
    else -> ""
}

private fun extractRuns(runs: JSONArray?): String {
    if (runs == null) return ""
    val builder = StringBuilder()
    for (index in 0 until runs.length()) {
        val run = runs.optJSONObject(index) ?: continue
        builder.append(run.optString("text"))
    }
    return builder.toString()
}

private fun cleanText(value: String): String {
    val decoded = value
        .replace("&amp;", "&")
        .replace("&#39;", "'")
        .replace("&#x27;", "'")
        .replace("&quot;", "\"")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace('\u00A0', ' ')
    return decoded.replace(WhitespacePattern, " ").trim()
}
