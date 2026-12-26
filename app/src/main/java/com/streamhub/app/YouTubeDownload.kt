package com.streamhub.app

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.exceptions.ExtractionException
import java.io.IOException
import java.net.URI
import java.net.URLDecoder

internal sealed interface YouTubeDownloadTarget {
    data class Video(val videoId: String) : YouTubeDownloadTarget
    data class Playlist(val url: String) : YouTubeDownloadTarget
}

private val YouTubeVideoIdPattern = Regex("[A-Za-z0-9_-]{11}")

internal fun parseYouTubeDownloadTarget(input: String): YouTubeDownloadTarget? {
    val raw = input.trim()
    if (raw.isEmpty()) return null
    val candidate = if (raw.startsWith("http://") || raw.startsWith("https://")) {
        raw
    } else {
        "https://$raw"
    }
    val uri = runCatching { URI(candidate) }.getOrNull() ?: return null
    var host = uri.host?.lowercase() ?: return null
    host = host.removePrefix("www.").removePrefix("m.").removePrefix("music.")
    val path = uri.path.orEmpty()
    val query = parseQuery(uri.rawQuery)
    val listId = query["list"]?.trim().orEmpty()
    if (host == "youtu.be") {
        val id = path.trim('/').substringBefore('/')
        return id.takeIf { YouTubeVideoIdPattern.matches(it) }
            ?.let { YouTubeDownloadTarget.Video(it) }
    }
    if (host != "youtube.com") return null
    if (path.startsWith("/playlist")) {
        if (listId.isNotBlank()) {
            return YouTubeDownloadTarget.Playlist("https://www.youtube.com/playlist?list=$listId")
        }
        return null
    }
    val videoId = query["v"]?.trim().orEmpty()
    if (videoId.isNotBlank()) {
        return videoId.takeIf { YouTubeVideoIdPattern.matches(it) }
            ?.let { YouTubeDownloadTarget.Video(it) }
    }
    if (path.startsWith("/shorts/") || path.startsWith("/live/") || path.startsWith("/embed/")) {
        val id = path.substringAfter('/').substringAfter('/').substringBefore('/')
        return id.takeIf { YouTubeVideoIdPattern.matches(it) }
            ?.let { YouTubeDownloadTarget.Video(it) }
    }
    return null
}

private fun parseQuery(rawQuery: String?): Map<String, String> {
    if (rawQuery.isNullOrBlank()) return emptyMap()
    return rawQuery.split('&').mapNotNull { part ->
        val index = part.indexOf('=')
        if (index <= 0) return@mapNotNull null
        val key = part.substring(0, index)
        val value = runCatching {
            URLDecoder.decode(part.substring(index + 1), "UTF-8")
        }.getOrDefault("")
        key to value
    }.toMap()
}

internal fun sanitizeFileName(input: String): String {
    val cleaned = input
        .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()
        .trim('.')
    return cleaned.take(80).ifBlank { "video_youtube" }
}

// Downloads the best muxed (audio + video) YouTube stream into
// Downloads/STREAMHUB through MediaStore. Separate video-only streams are not
// downloaded because the app cannot merge audio on the device without a muxer.
@UnstableApi
internal suspend fun downloadYouTubeVideo(
    context: Context,
    videoId: String,
    fallbackTitle: String,
    preferredHeight: Int? = null,
    onProgress: (Int) -> Unit = {},
): String = withContext(Dispatchers.IO) {
    val resolved = YouTubeStreamResolver.resolve(videoId)
    val muxed = selectYouTubeStreams(resolved, preferredHeight).muxed
        ?: selectYouTubeStreams(resolved, null).muxed
        ?: throw ExtractionException("Video ini tidak punya stream gabungan audio dan video untuk diunduh.")
    val streamUrl = muxed.content.orEmpty().trim()
    if (streamUrl.isEmpty()) throw ExtractionException("URL stream YouTube kosong.")

    val title = resolved.title.ifBlank { fallbackTitle }.ifBlank { "video_$videoId" }
    val webm = muxed.format?.mimeType == "video/webm"
    val extension = if (webm) "webm" else "mp4"
    val mimeType = if (webm) "video/webm" else "video/mp4"
    val fileName = "${sanitizeFileName(title)}_$videoId.$extension"

    val resolver = context.applicationContext.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
        put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
        put(
            MediaStore.MediaColumns.RELATIVE_PATH,
            "${Environment.DIRECTORY_DOWNLOADS}/STREAMHUB",
        )
        put(MediaStore.MediaColumns.IS_PENDING, 1)
    }
    val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
    val itemUri = resolver.insert(collection, values)
        ?: throw IOException("Tidak dapat membuat file unduhan.")

    try {
        resolver.openOutputStream(itemUri)?.use { output ->
            val dataSource = YouTubeHttpDataSourceFactory(
                rangeParameterEnabled = false,
                rnParameterEnabled = true,
            ).createDataSource()
            val dataSpec = DataSpec(Uri.parse(streamUrl))
            try {
                val contentLength = dataSource.open(dataSpec)
                val buffer = ByteArray(64 * 1024)
                var written = 0L
                var lastPercent = -1
                while (true) {
                    ensureActive()
                    val read = dataSource.read(buffer, 0, buffer.size)
                    if (read == C.RESULT_END_OF_INPUT) break
                    if (read <= 0) continue
                    output.write(buffer, 0, read)
                    written += read
                    if (contentLength != C.LENGTH_UNSET.toLong() && contentLength > 0) {
                        val percent = ((written * 100) / contentLength).toInt().coerceIn(0, 100)
                        if (percent != lastPercent) {
                            lastPercent = percent
                            onProgress(percent)
                        }
                    }
                }
            } finally {
                runCatching { dataSource.close() }
            }
        } ?: throw IOException("Tidak dapat membuka file unduhan.")
        val done = ContentValues().apply {
            put(MediaStore.MediaColumns.IS_PENDING, 0)
        }
        resolver.update(itemUri, done, null, null)
        onProgress(100)
        fileName
    } catch (error: Throwable) {
        runCatching { resolver.delete(itemUri, null, null) }
        if (error is CancellationException) throw error
        throw error
    }
}
