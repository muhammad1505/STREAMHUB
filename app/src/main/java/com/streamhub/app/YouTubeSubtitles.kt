package com.streamhub.app

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.zip.GZIPInputStream

internal data class SubtitleCue(
    val startMs: Long,
    val endMs: Long,
    val text: String,
)

private val SubtitleFormatParam = Regex("&fmt=[^&]*", RegexOption.IGNORE_CASE)
private val SubtitleTranslationParam = Regex("&tlang=[^&]*", RegexOption.IGNORE_CASE)
private val SubtitleTagPattern = Regex("<[^>]*>")
private val WhitespacePattern = Regex("\\s+")

internal fun subtitleFetchUrl(url: String): String {
    val cleaned = url.trim()
    if (cleaned.isEmpty()) return ""
    val stripped = cleaned
        .replace(SubtitleFormatParam, "")
        .replace(SubtitleTranslationParam, "")
    val separator = if (stripped.contains('?')) "&" else "?"
    return "$stripped${separator}fmt=vtt"
}

internal fun parseSubtitleCues(raw: String): List<SubtitleCue> {
    val normalized = raw
        .replace("\uFEFF", "")
        .replace("\r\n", "\n")
        .replace('\r', '\n')
    if (normalized.contains("-->")) return parseVttCues(normalized)
    if (normalized.contains("<p", ignoreCase = true)) return parseTtmlCues(normalized)
    return emptyList()
}

private fun parseVttCues(raw: String): List<SubtitleCue> {
    val cues = ArrayList<SubtitleCue>()
    val blocks = raw.split(Regex("\\n[ \\t]*\\n"))
    for (block in blocks) {
        val lines = block.lines().map { it.trimEnd() }
        val timingIndex = lines.indexOfFirst { it.contains("-->") }
        if (timingIndex < 0) continue
        val timingParts = lines[timingIndex].split("-->", limit = 2)
        val startToken = timingParts[0].trim()
            .split(WhitespacePattern)
            .firstOrNull()
            .orEmpty()
        val endToken = timingParts.getOrNull(1).orEmpty().trim()
            .split(WhitespacePattern)
            .firstOrNull()
            .orEmpty()
        val startMs = parseTimestampMs(startToken) ?: continue
        val endMs = parseTimestampMs(endToken) ?: continue
        if (endMs <= startMs) continue
        val text = lines.drop(timingIndex + 1)
            .map { cleanSubtitleText(it) }
            .filter { it.isNotBlank() }
            .joinToString("\n")
        if (text.isBlank()) continue
        cues.add(SubtitleCue(startMs = startMs, endMs = endMs, text = text))
    }
    return cues.sortedBy { it.startMs }
}

private val TtmlParagraphPattern = Regex(
    "<p[^>]*\\bbegin=\"([^\"]+)\"[^>]*\\bend=\"([^\"]+)\"[^>]*>(.*?)</p>",
    setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
)

private fun parseTtmlCues(raw: String): List<SubtitleCue> {
    val cues = ArrayList<SubtitleCue>()
    TtmlParagraphPattern.findAll(raw).forEach { match ->
        val startMs = parseTtmlTime(match.groupValues[1]) ?: return@forEach
        val endMs = parseTtmlTime(match.groupValues[2]) ?: return@forEach
        if (endMs <= startMs) return@forEach
        val text = cleanSubtitleText(match.groupValues[3].replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n"))
        if (text.isBlank()) return@forEach
        cues.add(SubtitleCue(startMs = startMs, endMs = endMs, text = text))
    }
    return cues.sortedBy { it.startMs }
}

private fun parseTtmlTime(raw: String): Long? {
    val value = raw.trim().lowercase(Locale.US)
    if (value.isEmpty()) return null
    if (value.endsWith("ms")) {
        return value.removeSuffix("ms").trim().toDoubleOrNull()?.toLong()
    }
    if (value.endsWith("s")) {
        return value.removeSuffix("s").trim().toDoubleOrNull()?.let { (it * 1000).toLong() }
    }
    return parseTimestampMs(value)
}

private fun parseTimestampMs(raw: String): Long? {
    val normalized = raw.trim().replace(',', '.')
    if (normalized.isEmpty()) return null
    val parts = normalized.split(':')
    if (parts.size !in 2..3) return null
    val secondsToken = parts.last()
    val seconds = secondsToken.substringBefore('.').toLongOrNull() ?: return null
    val fraction = secondsToken.substringAfter('.', "")
    val millis = if (fraction.isEmpty()) {
        0L
    } else {
        fraction.padEnd(3, '0').take(3).toLongOrNull() ?: return null
    }
    val minutes = parts[parts.size - 2].toLongOrNull() ?: return null
    val hours = if (parts.size == 3) parts[0].toLongOrNull() ?: return null else 0L
    return ((hours * 60 + minutes) * 60 + seconds) * 1000 + millis
}

internal fun cleanSubtitleText(raw: String): String {
    val withoutTags = SubtitleTagPattern.replace(raw, "")
    return withoutTags
        .replace("&nbsp;", " ")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("\u00A0", " ")
        .trim()
}

internal fun activeSubtitleCue(cues: List<SubtitleCue>, positionMs: Long): String? {
    if (cues.isEmpty() || positionMs < 0) return null
    var low = 0
    var high = cues.size - 1
    while (low <= high) {
        val mid = (low + high) ushr 1
        val cue = cues[mid]
        when {
            positionMs < cue.startMs -> high = mid - 1
            positionMs >= cue.endMs -> low = mid + 1
            else -> return cue.text
        }
    }
    return null
}

internal suspend fun fetchYouTubeSubtitle(url: String): List<SubtitleCue> =
    withContext(Dispatchers.IO) {
        try {
            val trimmed = url.trim()
            if (trimmed.isEmpty()) throw IOException("URL teks kosong.")
            val vttUrl = subtitleFetchUrl(trimmed)
            val vttBody = fetchSubtitleBody(vttUrl)
            val cues = parseSubtitleCues(vttBody)
            if (cues.isNotEmpty()) return@withContext cues
            if (vttUrl != trimmed) {
                val fallbackBody = try {
                    fetchSubtitleBody(trimmed)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    AppLog.warn("subtitle", "format teks cadangan gagal dimuat", error)
                    ""
                }
                val fallbackCues = parseSubtitleCues(fallbackBody)
                if (fallbackCues.isNotEmpty()) return@withContext fallbackCues
            }
            AppLog.warn("subtitle", "isi teks kosong atau tidak dikenali")
            emptyList()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            AppLog.warn("subtitle", "gagal memuat teks", error)
            throw error
        }
    }

private fun fetchSubtitleBody(url: String): String {
    val connection = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 20_000
        instanceFollowRedirects = true
        requestMethod = "GET"
        setRequestProperty("User-Agent", SUBTITLE_USER_AGENT)
        setRequestProperty("Accept-Language", "id,en;q=0.8")
        setRequestProperty("Accept-Encoding", "gzip")
    }
    try {
        val code = connection.responseCode
        if (code !in 200..299) throw IOException("HTTP $code")
        val rawStream = connection.inputStream
        val stream = if (connection.contentEncoding.orEmpty().contains("gzip", ignoreCase = true)) {
            GZIPInputStream(rawStream)
        } else {
            rawStream
        }
        return stream.use { it.readBytes().toString(Charsets.UTF_8) }
    } finally {
        connection.disconnect()
    }
}

private const val SUBTITLE_USER_AGENT =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:153.0) Gecko/20100101 Firefox/153.0"
