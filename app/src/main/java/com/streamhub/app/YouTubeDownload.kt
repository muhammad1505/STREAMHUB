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
import java.util.Locale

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

internal sealed interface YouTubeDownloadChoice {
    data class VideoWithAudio(val height: Int? = null) : YouTubeDownloadChoice
    data class VideoOnly(val height: Int) : YouTubeDownloadChoice
    data class AudioOnly(val itag: Int? = null) : YouTubeDownloadChoice
}

internal data class YouTubeDownloadOption(
    val choice: YouTubeDownloadChoice,
    val label: String,
    val detail: String,
)

internal data class YouTubeDownloadStream(
    val url: String,
    val extension: String,
    val mimeType: String,
    val fileNameSuffix: String,
)

internal fun buildYouTubeDownloadOptions(resolved: ResolvedYouTubePlayback): List<YouTubeDownloadOption> {
    val options = ArrayList<YouTubeDownloadOption>()
    resolved.muxedStreams
        .filter { it.content.orEmpty().isNotBlank() && it.height > 0 }
        .map { it.height }
        .distinct()
        .sortedDescending()
        .forEach { height ->
            val stream = resolved.muxedStreams.firstOrNull {
                it.height == height && it.content.orEmpty().isNotBlank()
            }
            val extension = videoExtensionFor(stream?.format?.mimeType.orEmpty())
            options.add(
                YouTubeDownloadOption(
                    choice = YouTubeDownloadChoice.VideoWithAudio(height),
                    label = "${height}p",
                    detail = "Video + audio • ${extension.uppercase(Locale.US)}",
                ),
            )
        }
    resolved.videoOnlyStreams
        .filter { it.content.orEmpty().isNotBlank() && it.height > 0 }
        .map { it.height }
        .distinct()
        .sortedDescending()
        .forEach { height ->
            val stream = resolved.videoOnlyStreams.firstOrNull {
                it.height == height && it.content.orEmpty().isNotBlank()
            }
            val extension = videoExtensionFor(stream?.format?.mimeType.orEmpty())
            options.add(
                YouTubeDownloadOption(
                    choice = YouTubeDownloadChoice.VideoOnly(height),
                    label = "${height}p",
                    detail = "Video saja tanpa suara • ${extension.uppercase(Locale.US)}",
                ),
            )
        }
    resolved.audioStreams
        .filter { it.content.orEmpty().isNotBlank() }
        .distinctBy { it.itag }
        .sortedByDescending { it.bitrate }
        .take(8)
        .forEach { stream ->
            val kbps = stream.bitrate / 1000
            val extension = audioExtensionFor(stream.format?.mimeType.orEmpty())
            options.add(
                YouTubeDownloadOption(
                    choice = YouTubeDownloadChoice.AudioOnly(stream.itag),
                    label = if (kbps > 0) "$kbps kbps" else "Audio",
                    detail = "Audio saja • ${extension.uppercase(Locale.US)}",
                ),
            )
        }
    return options
}

internal fun resolveYouTubeDownloadStream(
    resolved: ResolvedYouTubePlayback,
    choice: YouTubeDownloadChoice,
): YouTubeDownloadStream = when (choice) {
    is YouTubeDownloadChoice.VideoWithAudio -> {
        val selected = choice.height
            ?.let { height -> selectYouTubeStreams(resolved, height).muxed }
            ?: selectYouTubeStreams(resolved, null).muxed
            ?: throw ExtractionException(
                "Video ini tidak punya stream gabungan audio dan video untuk diunduh.",
            )
        val url = selected.content.orEmpty().trim()
        if (url.isEmpty()) throw ExtractionException("URL stream YouTube kosong.")
        val extension = videoExtensionFor(selected.format?.mimeType.orEmpty())
        YouTubeDownloadStream(
            url = url,
            extension = extension,
            mimeType = videoMimeType(extension),
            fileNameSuffix = "",
        )
    }
    is YouTubeDownloadChoice.VideoOnly -> {
        val stream = resolved.videoOnlyStreams.firstOrNull {
            it.height == choice.height && it.content.orEmpty().isNotBlank()
        } ?: resolved.videoOnlyStreams
            .filter { it.content.orEmpty().isNotBlank() }
            .maxByOrNull { it.height }
            ?: throw ExtractionException("Kualitas video ini tidak tersedia untuk diunduh.")
        val url = stream.content.orEmpty().trim()
        if (url.isEmpty()) throw ExtractionException("URL stream YouTube kosong.")
        val extension = videoExtensionFor(stream.format?.mimeType.orEmpty())
        YouTubeDownloadStream(
            url = url,
            extension = extension,
            mimeType = videoMimeType(extension),
            fileNameSuffix = "_${choice.height}p_tanpa_suara",
        )
    }
    is YouTubeDownloadChoice.AudioOnly -> {
        val stream = if (choice.itag != null) {
            resolved.audioStreams.firstOrNull {
                it.itag == choice.itag && it.content.orEmpty().isNotBlank()
            }
        } else {
            resolved.audioStreams
                .filter { it.content.orEmpty().isNotBlank() }
                .maxByOrNull { it.bitrate }
        } ?: throw ExtractionException("Audio untuk video ini tidak tersedia untuk diunduh.")
        val url = stream.content.orEmpty().trim()
        if (url.isEmpty()) throw ExtractionException("URL stream YouTube kosong.")
        val extension = audioExtensionFor(stream.format?.mimeType.orEmpty())
        val kbps = (stream.bitrate / 1000).coerceAtLeast(0)
        val suffix = if (kbps > 0) "_audio_${kbps}kbps" else "_audio"
        YouTubeDownloadStream(
            url = url,
            extension = extension,
            mimeType = audioMimeType(extension),
            fileNameSuffix = suffix,
        )
    }
}

private fun videoExtensionFor(mimeType: String): String {
    val lower = mimeType.lowercase(Locale.US)
    return when {
        lower.contains("webm") -> "webm"
        lower.contains("3gpp") -> "3gp"
        else -> "mp4"
    }
}

private fun audioExtensionFor(mimeType: String): String {
    val lower = mimeType.lowercase(Locale.US)
    return if (lower.contains("webm")) "webm" else "m4a"
}

private fun videoMimeType(extension: String): String = when (extension) {
    "webm" -> "video/webm"
    "3gp" -> "video/3gpp"
    else -> "video/mp4"
}

private fun audioMimeType(extension: String): String =
    if (extension == "webm") "audio/webm" else "audio/mp4"

// Downloads the selected YouTube stream into Downloads/STREAMHUB through
// MediaStore. Video-only and audio-only choices are saved as separate files;
// the app cannot merge them on the device without a muxer.
@UnstableApi
internal suspend fun downloadYouTubeVideo(
    context: Context,
    videoId: String,
    fallbackTitle: String,
    preferredHeight: Int? = null,
    choice: YouTubeDownloadChoice = YouTubeDownloadChoice.VideoWithAudio(preferredHeight),
    onProgress: (Int) -> Unit = {},
): String = withContext(Dispatchers.IO) {
    val resolved = YouTubeStreamResolver.resolve(videoId)
    val target = resolveYouTubeDownloadStream(resolved, choice)
    val streamUrl = target.url

    val title = resolved.title.ifBlank { fallbackTitle }.ifBlank { "video_$videoId" }
    val fileName =
        "${sanitizeFileName(title)}_$videoId${target.fileNameSuffix}.${target.extension}"
    val mimeType = target.mimeType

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
