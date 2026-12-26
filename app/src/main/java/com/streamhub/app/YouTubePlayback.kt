package com.streamhub.app

import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.AccountTerminatedException
import org.schabi.newpipe.extractor.exceptions.AgeRestrictedContentException
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.ExtractionException
import org.schabi.newpipe.extractor.exceptions.GeographicRestrictionException
import org.schabi.newpipe.extractor.exceptions.PaidContentException
import org.schabi.newpipe.extractor.exceptions.PrivateContentException
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.VideoStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.Charset
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.GZIPInputStream

private const val MAX_VIDEO_HEIGHT = 1080

internal data class TrackOption(
    val url: String,
    val itag: Int,
    val mimeType: String,
    val codec: String?,
    val bitrate: Int,
    val height: Int,
    val videoOnly: Boolean,
)

internal fun pickMuxedVideo(tracks: List<TrackOption>): TrackOption? {
    val muxed = tracks.filter { !it.videoOnly && it.url.isNotBlank() }
    if (muxed.isEmpty()) return null
    val mp4 = muxed.filter { it.mimeType == "video/mp4" }
    val pool = if (mp4.isNotEmpty()) mp4 else muxed
    return pool.maxWithOrNull(compareBy<TrackOption> { it.height }.thenBy { it.bitrate })
}

internal fun pickVideoOnly(tracks: List<TrackOption>): TrackOption? {
    val candidates = tracks.filter {
        it.videoOnly && it.url.isNotBlank() && it.height in 1..MAX_VIDEO_HEIGHT
    }
    if (candidates.isEmpty()) return null
    val mp4Avc = candidates.filter {
        it.mimeType == "video/mp4" && (it.codec == null || it.codec.startsWith("avc1"))
    }
    val mp4 = candidates.filter { it.mimeType == "video/mp4" }
    val pool = when {
        mp4Avc.isNotEmpty() -> mp4Avc
        mp4.isNotEmpty() -> mp4
        else -> candidates
    }
    return pool.maxWithOrNull(compareBy<TrackOption> { it.height }.thenBy { it.bitrate })
}

internal fun pickAudio(tracks: List<TrackOption>): TrackOption? {
    val candidates = tracks.filter { it.mimeType.startsWith("audio/") && it.url.isNotBlank() }
    if (candidates.isEmpty()) return null
    val m4a = candidates.filter { it.mimeType == "audio/mp4" }
    val pool = if (m4a.isNotEmpty()) m4a else candidates
    return pool.maxByOrNull { it.bitrate }
}

internal fun youtubePlaybackErrorMessage(error: Throwable): String = when (error) {
    is ReCaptchaException ->
        "YouTube meminta verifikasi. Coba lagi beberapa saat lagi."
    is AgeRestrictedContentException ->
        "Video ini dibatasi umur dan tidak dapat diputar."
    is GeographicRestrictionException ->
        "Video ini tidak tersedia di wilayahmu."
    is PaidContentException ->
        "Video ini berbayar dan tidak dapat diputar."
    is PrivateContentException ->
        "Video ini bersifat pribadi dan tidak dapat diputar."
    is AccountTerminatedException ->
        "Kanal video ini sudah ditutup."
    is ContentNotAvailableException ->
        "Video ini tidak tersedia."
    is IOException ->
        "Tidak dapat terhubung ke YouTube. Periksa koneksi internet lalu coba lagi."
    is ExtractionException ->
        "Gagal menyiapkan video. Coba lagi."
    else ->
        "Gagal memuat video. Coba lagi."
}

internal data class ResolvedYouTubePlayback(
    val title: String,
    val uploader: String,
    val description: String,
    val durationSeconds: Long,
    val viewCount: Long,
    val likeCount: Long,
    val muxedStreams: List<VideoStream>,
    val videoOnlyStreams: List<VideoStream>,
    val audioStreams: List<AudioStream>,
)

internal data class SelectedYouTubeStreams(
    val muxed: VideoStream?,
    val videoOnly: VideoStream?,
    val audio: AudioStream?,
)

internal fun selectYouTubeStreams(
    resolved: ResolvedYouTubePlayback,
    height: Int?,
): SelectedYouTubeStreams {
    val muxedOptions = resolved.muxedStreams.map { it.toTrackOption() }
    val videoOptions = resolved.videoOnlyStreams.map { it.toTrackOption() }
    val audioOptions = resolved.audioStreams.map { it.toTrackOption() }
    if (height == null) {
        return SelectedYouTubeStreams(
            muxed = resolveVideo(resolved.muxedStreams, pickMuxedVideo(muxedOptions)),
            videoOnly = resolveVideo(resolved.videoOnlyStreams, pickVideoOnly(videoOptions)),
            audio = resolveAudio(resolved.audioStreams, pickAudio(audioOptions)),
        )
    }
    val muxed = resolveVideo(
        resolved.muxedStreams,
        pickMuxedVideo(muxedOptions.filter { it.height == height }),
    )
    if (muxed != null) {
        return SelectedYouTubeStreams(muxed = muxed, videoOnly = null, audio = null)
    }
    return SelectedYouTubeStreams(
        muxed = null,
        videoOnly = resolveVideo(
            resolved.videoOnlyStreams,
            pickVideoOnly(videoOptions.filter { it.height == height }),
        ),
        audio = resolveAudio(resolved.audioStreams, pickAudio(audioOptions)),
    )
}

internal fun availableQualityHeights(resolved: ResolvedYouTubePlayback): List<Int> {
    val muxedOptions = resolved.muxedStreams.map { it.toTrackOption() }
    val videoOptions = resolved.videoOnlyStreams.map { it.toTrackOption() }
    val hasAudio = pickAudio(resolved.audioStreams.map { it.toTrackOption() }) != null
    return qualityHeights(muxedOptions, videoOptions, hasAudio)
}

internal fun qualityHeights(
    muxedTracks: List<TrackOption>,
    videoOnlyTracks: List<TrackOption>,
    hasAudio: Boolean,
): List<Int> {
    val heights = HashSet<Int>()
    muxedTracks
        .filter { !it.videoOnly && it.url.isNotBlank() && it.height in 1..MAX_VIDEO_HEIGHT }
        .forEach { heights.add(it.height) }
    if (hasAudio) {
        videoOnlyTracks
            .filter { it.videoOnly && it.url.isNotBlank() && it.height in 1..MAX_VIDEO_HEIGHT }
            .forEach { heights.add(it.height) }
    }
    return heights.sortedDescending()
}

private fun resolveVideo(streams: List<VideoStream>, option: TrackOption?): VideoStream? =
    option?.let { choice ->
        streams.firstOrNull { it.itag == choice.itag && it.content == choice.url }
    }

private fun resolveAudio(streams: List<AudioStream>, option: TrackOption?): AudioStream? =
    option?.let { choice ->
        streams.firstOrNull { it.itag == choice.itag && it.content == choice.url }
    }

internal fun formatCount(count: Long): String {
    if (count < 0) return "-"
    return when {
        count >= 1_000_000_000L -> formatCompact(count, 1_000_000_000.0, "M")
        count >= 1_000_000L -> formatCompact(count, 1_000_000.0, "jt")
        count >= 1_000L -> formatCompact(count, 1_000.0, "rb")
        else -> count.toString()
    }
}

private fun formatCompact(count: Long, divisor: Double, suffix: String): String {
    val value = count / divisor
    val rounded = kotlin.math.round(value * 10) / 10
    val text = if (rounded % 1.0 == 0.0) {
        rounded.toLong().toString()
    } else {
        rounded.toString().replace('.', ',')
    }
    return "$text $suffix"
}

internal object YouTubeStreamResolver {
    private val initialized = AtomicBoolean(false)

    fun ensureInitialized() {
        if (initialized.compareAndSet(false, true)) {
            NewPipe.init(
                NewPipeDownloader(),
                Localization("id", "ID"),
                ContentCountry("ID"),
            )
        }
    }

    fun resolve(videoId: String): ResolvedYouTubePlayback {
        ensureInitialized()
        val info = StreamInfo.getInfo(
            ServiceList.YouTube,
            "https://www.youtube.com/watch?v=$videoId",
        )
        val videoStreams = info.videoStreams.orEmpty()
        val videoOnlyStreams = info.videoOnlyStreams.orEmpty()
        val audioStreams = info.audioStreams.orEmpty()

        val hasMuxed = pickMuxedVideo(videoStreams.map { it.toTrackOption() }) != null
        val hasSplit = pickVideoOnly(videoOnlyStreams.map { it.toTrackOption() }) != null &&
            pickAudio(audioStreams.map { it.toTrackOption() }) != null
        if (!hasMuxed && !hasSplit) {
            throw ExtractionException("Tidak ada stream YouTube yang dapat diputar.")
        }
        return ResolvedYouTubePlayback(
            title = info.name.orEmpty(),
            uploader = info.uploaderName.orEmpty(),
            description = cleanYouTubeDescription(info.description?.content().orEmpty()),
            durationSeconds = info.duration,
            viewCount = info.viewCount,
            likeCount = info.likeCount,
            muxedStreams = videoStreams,
            videoOnlyStreams = videoOnlyStreams,
            audioStreams = audioStreams,
        )
    }
}

private val HtmlBreakPattern = Regex("<br\\s*/?>", RegexOption.IGNORE_CASE)
private val HtmlTagPattern = Regex("<[^>]+>")
private val ExtraBlankLinesPattern = Regex("\\n{3,}")

internal fun cleanYouTubeDescription(raw: String): String {
    val withBreaks = HtmlBreakPattern.replace(raw, "\n")
    val noTags = HtmlTagPattern.replace(withBreaks, "")
    val decoded = noTags
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&#x27;", "'")
        .replace('\u00A0', ' ')
    return decoded
        .lines()
        .joinToString("\n") { it.trimEnd() }
        .replace(ExtraBlankLinesPattern, "\n\n")
        .trim()
}

internal fun VideoStream.toTrackOption(): TrackOption = TrackOption(
    url = content.orEmpty(),
    itag = itag,
    mimeType = format?.mimeType.orEmpty(),
    codec = codec,
    bitrate = bitrate,
    height = height,
    videoOnly = isVideoOnly,
)

internal fun AudioStream.toTrackOption(): TrackOption = TrackOption(
    url = content.orEmpty(),
    itag = itag,
    mimeType = format?.mimeType.orEmpty(),
    codec = codec,
    bitrate = bitrate,
    height = 0,
    videoOnly = false,
)

// A small downloader for NewPipeExtractor. It replaces OkHttp so the APK does
// not grow by another HTTP client; it passes request headers through and
// decodes gzip manually because HttpURLConnection stops doing that when the
// Accept-Encoding header is set by the caller.
internal class NewPipeDownloader : Downloader() {
    override fun execute(request: Request): Response {
        var currentUrl = request.url()
        var method = request.httpMethod().uppercase()
        var body: ByteArray? = request.dataToSend()
        var redirects = 0

        while (true) {
            val connection = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = false
                requestMethod = method
            }
            val headers = LinkedHashMap<String, String>()
            headers["User-Agent"] = USER_AGENT
            headers["Accept-Encoding"] = "gzip"
            request.headers().forEach { (name, values) ->
                if (values.isNotEmpty()) {
                    headers.keys.removeAll { it.equals(name, ignoreCase = true) }
                    headers[name] = values.first()
                }
            }
            headers.forEach { (name, value) ->
                try {
                    connection.setRequestProperty(name, value)
                } catch (_: IllegalArgumentException) {
                }
            }
            if (body != null) {
                connection.doOutput = true
                connection.setFixedLengthStreamingMode(body.size)
            }

            try {
                connection.connect()
                body?.let { data ->
                    connection.outputStream.use { stream -> stream.write(data) }
                }
            } catch (error: IOException) {
                connection.disconnect()
                throw error
            }

            val code = connection.responseCode
            val message = connection.responseMessage.orEmpty()
            val location = connection.getHeaderField("Location")
            if (code in 300..399 && location != null && redirects < MAX_REDIRECTS) {
                runCatching { connection.errorStream?.close() }
                runCatching { connection.inputStream.close() }
                connection.disconnect()
                currentUrl = URL(URL(currentUrl), location).toString()
                if (method == "POST" && code != 307 && code != 308) {
                    method = "GET"
                    body = null
                }
                redirects++
                continue
            }
            if (code == 429) {
                connection.disconnect()
                throw ReCaptchaException("reCaptcha Challenge requested", currentUrl)
            }

            val responseHeaders = HashMap<String, List<String>>()
            connection.headerFields?.forEach { (key, value) ->
                if (key != null && value != null) {
                    responseHeaders[key] = value
                }
            }
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val contentEncoding = connection.contentEncoding.orEmpty()
            val text = if (stream == null) {
                ""
            } else {
                val decoded: InputStream = if (contentEncoding.contains("gzip", ignoreCase = true)) {
                    GZIPInputStream(stream)
                } else {
                    stream
                }
                decoded.use { it.readBytes().toString(charsetOf(connection.contentType)) }
            }
            connection.disconnect()
            return Response(code, message, responseHeaders, text, currentUrl)
        }
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 15_000
        const val READ_TIMEOUT_MS = 30_000
        const val MAX_REDIRECTS = 5
        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:153.0) Gecko/20100101 Firefox/153.0"
        val CharsetPattern = Regex("charset=([^;\\s]+)", RegexOption.IGNORE_CASE)

        fun charsetOf(contentType: String?): Charset {
            val match = CharsetPattern.find(contentType.orEmpty()) ?: return Charsets.UTF_8
            return runCatching { Charset.forName(match.groupValues[1]) }.getOrDefault(Charsets.UTF_8)
        }
    }
}
