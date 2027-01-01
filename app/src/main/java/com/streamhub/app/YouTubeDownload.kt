package com.streamhub.app

import kotlinx.coroutines.sync.withPermit
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLException
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.exceptions.ExtractionException
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.VideoStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.URI
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

internal sealed interface YouTubeDownloadTarget {
    data class Video(val videoId: String) : YouTubeDownloadTarget
    data class Playlist(val url: String) : YouTubeDownloadTarget
}

// Kegagalan unduhan dengan pesan yang layak ditampilkan ke pengguna. Penyebab
// teknis tetap disimpan untuk log dan ditelusuri lewat AppLog.
internal class DownloadException(message: String, cause: Throwable? = null) : IOException(message, cause)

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
        .replace(Regex("#\\S+|[\\p{So}\\p{Cf}\\uFE0F]"), " ")
        .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()
        .trim('.')
    val short = if (cleaned.length <= 70) cleaned else cleaned.take(70).substringBeforeLast(' ')
    return short.trim(' ', '-', '_', '.').ifBlank { "video_youtube" }
}

// Kombinasi codec dan kontainer yang disediakan YouTube.
internal enum class YouTubeVideoFormat(val extension: String, val codecName: String, val codecPrefix: String) {
    H264("mp4", "H.264", "avc1"),
    VP9("webm", "VP9", "vp"),
    AV1("mp4", "AV1", "av01"),
}

// height = angka "p" YouTube. itag terisi bila pilihan berasal dari daftar
// format video itu sendiri; kosong berarti baru preferensi (kualitas cepat).
internal sealed interface YouTubeDownloadChoice {
    data class VideoWithAudio(val height: Int? = null, val itag: Int? = null) : YouTubeDownloadChoice
    data class VideoOnly(
        val height: Int,
        val itag: Int? = null,
        val format: YouTubeVideoFormat = YouTubeVideoFormat.H264,
    ) : YouTubeDownloadChoice
    data class AudioOnly(
        val itag: Int? = null,
        val extension: String? = null,
        val kbps: Int = 0,
    ) : YouTubeDownloadChoice

    // Audio dikonversi FFmpeg; bitrate 0 = mengikuti sumber.
    data class Converted(val format: String, val bitrate: Int = 0) : YouTubeDownloadChoice

    // Video-only + audio yang digabung di perangkat: H.264/AV1 + AAC menjadi
    // MP4, VP9 + Opus menjadi WebM.
    data class Merged(
        val height: Int,
        val format: YouTubeVideoFormat = YouTubeVideoFormat.H264,
        val videoItag: Int? = null,
        val audioItag: Int? = null,
    ) : YouTubeDownloadChoice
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

private data class VideoVariant(
    val quality: Int,
    val format: YouTubeVideoFormat,
    val itag: Int,
    val fps: Int,
    val bitrate: Int,
)

private fun videoFormatOf(stream: VideoStream): YouTubeVideoFormat? {
    val codec = stream.codec.orEmpty().lowercase(Locale.US)
    return when (stream.format?.mimeType) {
        "video/webm" -> YouTubeVideoFormat.VP9.takeIf { codec.isEmpty() || codec.startsWith("vp") }
        "video/mp4" -> when {
            codec.isEmpty() || codec.startsWith("avc1") -> YouTubeVideoFormat.H264
            codec.startsWith("av01") -> YouTubeVideoFormat.AV1
            else -> null
        }
        else -> null
    }
}

// Satu stream terbaik untuk tiap pasangan kualitas + format yang benar-benar ada.
private fun videoVariants(streams: List<VideoStream>): List<VideoVariant> = streams
    .filter { it.content.orEmpty().isNotBlank() }
    .mapNotNull { stream ->
        val format = videoFormatOf(stream) ?: return@mapNotNull null
        val quality = youtubeQuality(stream)
        if (quality <= 0) {
            null
        } else {
            VideoVariant(quality, format, stream.itag, stream.fps, stream.bitrate)
        }
    }
    .groupBy { it.quality to it.format }
    .map { (_, same) -> same.maxWith(compareBy<VideoVariant> { it.fps }.thenBy { it.bitrate }) }
    .sortedWith(compareByDescending<VideoVariant> { it.quality }.thenBy { it.format.ordinal })

// Bitrate tertinggi dulu. Untuk video ber-sulih suara, trek asli yang dipakai.
private fun audioTracks(streams: List<AudioStream>): List<AudioStream> = streams
    .filter { it.content.orEmpty().isNotBlank() }
    .sortedWith(
        compareByDescending<AudioStream> {
            it.audioTrackType == null || it.audioTrackType == AudioTrackType.ORIGINAL
        }.thenByDescending { it.bitrate },
    )
    .distinctBy { it.itag }
    .sortedByDescending { it.bitrate }

private fun qualityText(quality: Int, fps: Int): String =
    if (fps > 30) "${quality}p$fps" else "${quality}p"

private fun videoWithAudioOptions(
    resolved: ResolvedYouTubePlayback,
    variants: List<VideoVariant>,
    audio: List<AudioStream>,
    canMuxAv1: Boolean,
): List<YouTubeDownloadOption> {
    val muxed = resolved.muxedStreams
        .filter { it.content.orEmpty().isNotBlank() && youtubeQuality(it) > 0 }
    val m4a = audio.firstOrNull { it.format?.mimeType == "audio/mp4" }
    val webmAudio = audio.firstOrNull { it.format?.mimeType == "audio/webm" }
    val qualities = (muxed.map { youtubeQuality(it) } + variants.map { it.quality })
        .distinct()
        .sortedDescending()
    val options = ArrayList<YouTubeDownloadOption>()
    for (quality in qualities) {
        val here = ArrayList<YouTubeDownloadOption>()
        val muxedHere = muxed.filter { youtubeQuality(it) == quality }

        fun addMuxed(stream: VideoStream) {
            val extension = videoExtensionFor(stream.format?.mimeType.orEmpty())
            here.add(
                YouTubeDownloadOption(
                    choice = YouTubeDownloadChoice.VideoWithAudio(quality, stream.itag),
                    label = qualityText(quality, stream.fps),
                    detail = "Video + audio • ${extension.uppercase(Locale.US)}",
                ),
            )
        }

        fun addMerged(format: YouTubeVideoFormat, track: AudioStream?) {
            val video = variants.firstOrNull { it.quality == quality && it.format == format } ?: return
            if (track == null) return
            here.add(
                YouTubeDownloadOption(
                    choice = YouTubeDownloadChoice.Merged(quality, format, video.itag, track.itag),
                    label = qualityText(quality, video.fps),
                    detail = "Video + audio • ${format.extension.uppercase(Locale.US)} (${format.codecName})",
                ),
            )
        }

        // Stream gabungan bawaan YouTube didahulukan karena tidak perlu digabung.
        val muxedMp4 = muxedHere.firstOrNull { it.format?.mimeType == "video/mp4" }
        if (muxedMp4 != null) addMuxed(muxedMp4) else addMerged(YouTubeVideoFormat.H264, m4a)
        val muxedWebm = muxedHere.firstOrNull { it.format?.mimeType == "video/webm" }
        if (muxedWebm != null) addMuxed(muxedWebm) else addMerged(YouTubeVideoFormat.VP9, webmAudio)
        // AV1 hanya bila tidak ada format lain di kualitas ini (MediaMuxer Android 14+).
        if (here.isEmpty() && canMuxAv1) addMerged(YouTubeVideoFormat.AV1, m4a)
        if (here.isEmpty()) muxedHere.firstOrNull()?.let { addMuxed(it) }
        options.addAll(here)
    }
    return options
}

// Daftar pilihan dibangun dari stream milik video ini saja, jadi kualitas yang
// tidak disediakan video tidak pernah muncul.
internal fun buildYouTubeDownloadOptions(
    resolved: ResolvedYouTubePlayback,
    canMuxAv1: Boolean = Build.VERSION.SDK_INT >= 34,
): List<YouTubeDownloadOption> {
    val variants = videoVariants(resolved.videoOnlyStreams)
    val audio = audioTracks(resolved.audioStreams)
    val options = ArrayList<YouTubeDownloadOption>()
    options.addAll(videoWithAudioOptions(resolved, variants, audio, canMuxAv1))
    variants.forEach { video ->
        options.add(
            YouTubeDownloadOption(
                choice = YouTubeDownloadChoice.VideoOnly(video.quality, video.itag, video.format),
                label = qualityText(video.quality, video.fps),
                detail = "Video saja tanpa suara • " +
                    "${video.format.extension.uppercase(Locale.US)} (${video.format.codecName})",
            ),
        )
    }
    audio.forEach { stream ->
        val kbps = (if (stream.bitrate > 0) stream.bitrate / 1000 else stream.averageBitrate)
            .coerceAtLeast(0)
        val extension = audioExtensionFor(stream.format?.mimeType.orEmpty())
        val codec = if (extension == "m4a") "AAC" else "Opus"
        options.add(
            YouTubeDownloadOption(
                choice = YouTubeDownloadChoice.AudioOnly(stream.itag, extension, kbps),
                label = if (kbps > 0) "$kbps kbps" else "Audio",
                detail = "Audio saja • ${extension.uppercase(Locale.US)} ($codec)",
            ),
        )
    }
    return options
}

// "Kualitas cepat" hanya batas atas. Yang dipakai adalah kualitas tertinggi milik
// video ini yang tidak melewati batas, atau yang terdekat di atasnya.
internal fun adaptDownloadChoice(
    resolved: ResolvedYouTubePlayback,
    choice: YouTubeDownloadChoice,
    canMuxAv1: Boolean = Build.VERSION.SDK_INT >= 34,
): YouTubeDownloadChoice {
    val limit = when {
        choice is YouTubeDownloadChoice.Merged && choice.videoItag == null -> choice.height
        choice is YouTubeDownloadChoice.VideoWithAudio && choice.itag == null -> choice.height ?: 1080
        choice is YouTubeDownloadChoice.AudioOnly && choice.itag == null -> {
            val audio = buildYouTubeDownloadOptions(resolved, canMuxAv1)
                .map { it.choice }
                .filterIsInstance<YouTubeDownloadChoice.AudioOnly>()
            return audio.firstOrNull { it.extension == "m4a" } ?: audio.firstOrNull() ?: choice
        }
        else -> return choice
    }
    val candidates = buildYouTubeDownloadOptions(resolved, canMuxAv1).mapNotNull { option ->
        when (val candidate = option.choice) {
            is YouTubeDownloadChoice.Merged -> candidate.height to candidate
            is YouTubeDownloadChoice.VideoWithAudio -> candidate.height?.let { it to candidate }
            else -> null
        }
    }
    val qualities = candidates.map { it.first }
    val target = qualities.filter { it <= limit }.maxOrNull() ?: qualities.minOrNull() ?: return choice
    // Daftar sudah menaruh MP4 lebih dulu di tiap kualitas.
    return candidates.first { it.first == target }.second
}

internal fun resolveYouTubeDownloadStream(
    resolved: ResolvedYouTubePlayback,
    choice: YouTubeDownloadChoice,
): YouTubeDownloadStream = when (choice) {
    is YouTubeDownloadChoice.VideoWithAudio -> {
        val selected = resolved.muxedStreams.firstOrNull {
            it.itag == choice.itag && it.content.orEmpty().isNotBlank()
        }
            ?: choice.height?.let { height -> selectYouTubeStreams(resolved, height).muxed }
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
            fileNameSuffix = youtubeQuality(selected).let { if (it > 0) "_${it}p" else "" },
        )
    }
    is YouTubeDownloadChoice.Converted -> throw ExtractionException("Format ini hanya bisa diunduh lewat yt-dlp.")
    is YouTubeDownloadChoice.Merged -> throw ExtractionException("Kualitas ini hanya bisa diunduh lewat yt-dlp.")
    is YouTubeDownloadChoice.VideoOnly -> {
        val usable = resolved.videoOnlyStreams.filter { it.content.orEmpty().isNotBlank() }
        // Tidak diam-diam ganti ke kualitas lain: nama file harus sesuai isinya.
        val stream = usable.firstOrNull { it.itag == choice.itag }
            ?: usable.firstOrNull {
                youtubeQuality(it) == choice.height && videoFormatOf(it) == choice.format
            }
            ?: throw ExtractionException("Kualitas video ini tidak tersedia untuk diunduh.")
        val url = stream.content.orEmpty().trim()
        if (url.isEmpty()) throw ExtractionException("URL stream YouTube kosong.")
        val extension = videoExtensionFor(stream.format?.mimeType.orEmpty())
        YouTubeDownloadStream(
            url = url,
            extension = extension,
            mimeType = videoMimeType(extension),
            fileNameSuffix = ytDlpFileNameSuffix(choice),
        )
    }
    is YouTubeDownloadChoice.AudioOnly -> {
        val tracks = audioTracks(resolved.audioStreams)
        val stream = if (choice.itag != null) {
            tracks.firstOrNull { it.itag == choice.itag }
        } else {
            tracks.firstOrNull()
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

// Id format yt-dlp sama dengan itag. Cadangannya tetap di kualitas dan codec
// yang sama (format_note = label "1080p"), bukan turun diam-diam.
internal fun ytDlpFormatSelector(choice: YouTubeDownloadChoice): String = when (choice) {
    // Wadah sumber sengaja beda dari target supaya bitrate pilihan benar-benar diterapkan.
    is YouTubeDownloadChoice.Converted -> when {
        choice.bitrate > 0 && choice.format == "m4a" -> "bestaudio[ext=webm]/bestaudio/best"
        choice.bitrate > 0 && choice.format == "opus" -> "bestaudio[ext=m4a]/bestaudio/best"
        else -> "bestaudio/best"
    }
    is YouTubeDownloadChoice.Merged -> {
        val format = choice.format
        val anyVideo = "bestvideo[vcodec^=${format.codecPrefix}][ext=${format.extension}]"
        val video = choice.videoItag
            ?.let { "$it/$anyVideo[format_note^=${choice.height}p]" }
            ?: anyVideo
        val anyAudio = "bestaudio[ext=${if (format == YouTubeVideoFormat.VP9) "webm" else "m4a"}]"
        val audio = choice.audioItag
            ?.let { "$it/bestaudio[format_id^=$it-]/$anyAudio" }
            ?: anyAudio
        "$video,$audio"
    }
    is YouTubeDownloadChoice.VideoWithAudio -> {
        val height = choice.height
        val itag = choice.itag
        when {
            itag != null && height != null -> "$itag/best[format_note^=${height}p]"
            height != null -> "best[height<=$height][ext=mp4]/best[height<=$height]/best[ext=mp4]/best"
            else -> "best[ext=mp4]/best"
        }
    }
    is YouTubeDownloadChoice.VideoOnly -> {
        val height = choice.height
        val format = choice.format
        if (choice.itag != null) {
            "${choice.itag}/bestvideo[format_note^=${height}p]" +
                "[vcodec^=${format.codecPrefix}][ext=${format.extension}]"
        } else {
            "bestvideo[height<=$height][ext=mp4]/bestvideo[height<=$height]/bestvideo"
        }
    }
    is YouTubeDownloadChoice.AudioOnly -> {
        val itag = choice.itag
        when {
            itag == null -> "bestaudio[ext=m4a]/bestaudio"
            choice.extension != null ->
                "$itag/bestaudio[format_id^=$itag-]/bestaudio[ext=${choice.extension}]"
            else -> "bestaudio[format_id=$itag]/bestaudio[ext=m4a]/bestaudio"
        }
    }
}

// Preferensi tanpa daftar format (NewPipe gagal): "res" milik yt-dlp memakai sisi
// terpendek, sehingga video vertikal pun benar.
internal fun ytDlpSortOrder(choice: YouTubeDownloadChoice): String? =
    if (choice is YouTubeDownloadChoice.Merged && choice.videoItag == null) {
        "res:${choice.height}"
    } else {
        null
    }

internal fun ytDlpFileNameSuffix(choice: YouTubeDownloadChoice): String = when (choice) {
    is YouTubeDownloadChoice.VideoWithAudio -> choice.height?.let { "_${it}p" }.orEmpty()
    is YouTubeDownloadChoice.VideoOnly ->
        "_${choice.height}p${av1Suffix(choice.format)}_tanpa_suara"
    is YouTubeDownloadChoice.AudioOnly ->
        if (choice.kbps > 0) "_audio_${choice.kbps}kbps" else "_audio"
    is YouTubeDownloadChoice.Converted ->
        if (choice.bitrate > 0) "_audio_${choice.bitrate}kbps" else "_audio"
    // Tanpa itag, kualitas hasil unduhan belum pasti sehingga tidak ditulis.
    is YouTubeDownloadChoice.Merged ->
        if (choice.videoItag != null) "_${choice.height}p${av1Suffix(choice.format)}" else ""
}

private fun av1Suffix(format: YouTubeVideoFormat): String =
    if (format == YouTubeVideoFormat.AV1) "_AV1" else ""

private fun mimeTypeForFileExtension(extension: String, audioOnly: Boolean): String {
    val lower = extension.lowercase(Locale.US)
    if (audioOnly) {
        return when (lower) {
            "webm" -> "audio/webm"
            "mp3" -> "audio/mpeg"
            "opus" -> "audio/opus"
            "ogg" -> "audio/ogg"
            "flac" -> "audio/flac"
            "wav" -> "audio/wav"
            "aac" -> "audio/aac"
            else -> "audio/mp4"
        }
    }
    return when (lower) {
        "webm" -> "video/webm"
        "mkv" -> "video/x-matroska"
        "3gp" -> "video/3gpp"
        "mov" -> "video/quicktime"
        else -> "video/mp4"
    }
}

// yt-dlp resmi yang dipaketkan di aset aplikasi (lihat engine.json). Library
// youtubedl-android 0.18.1 masih membawa yt-dlp lama di res/raw yang sudah
// tidak cocok dengan YouTube saat ini, jadi aset ini dipasang ke lokasi yang
// dipakai library sebelum YoutubeDL.init(), dengan verifikasi SHA-256.
private const val YTDLP_ENGINE_VERSION = "2026.10.21"
private const val YTDLP_ENGINE_SHA256 =
    "b7af77f686e95f7845ce8d09d21957718febb8b48b30555adb9dd2292ad7bf14"

private fun sha256Hex(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }
}

internal fun installBundledYtDlpEngine(context: Context) {
    val target = File(
        context.applicationContext.noBackupFilesDir,
        "youtubedl-android/yt-dlp/yt-dlp",
    )
    if (target.isFile && sha256Hex(target) == YTDLP_ENGINE_SHA256) return
    target.parentFile?.mkdirs()
    val temporary = File(target.parentFile, "yt-dlp.tmp")
    try {
        context.applicationContext.assets.open("yt-dlp").use { input ->
            FileOutputStream(temporary).use { output ->
                input.copyTo(output)
                output.fd.sync()
            }
        }
        val actual = sha256Hex(temporary)
        require(actual == YTDLP_ENGINE_SHA256) { "Verifikasi mesin yt-dlp $YTDLP_ENGINE_VERSION gagal." }
        if (!temporary.renameTo(target)) {
            target.delete()
            require(temporary.renameTo(target)) { "Gagal memasang mesin yt-dlp." }
        }
    } finally {
        temporary.delete()
    }
}

private val ytDlpInitLock = Any()
private val ytDlpInitialized = AtomicBoolean(false)

private fun ensureYtDlpInitialized(context: Context) {
    if (ytDlpInitialized.get()) return
    synchronized(ytDlpInitLock) {
        if (!ytDlpInitialized.get()) {
            try {
                installBundledYtDlpEngine(context)
                YoutubeDL.getInstance().init(context.applicationContext)
                com.yausername.ffmpeg.FFmpeg.getInstance().init(context.applicationContext)
                ytDlpInitialized.set(true)
                AppLog.info("download", "mesin yt-dlp dan FFmpeg siap")
            } catch (error: Throwable) {
                AppLog.error("download", "inisialisasi mesin yt-dlp gagal", error)
                throw error
            }
        }
    }
}

private val YtDlpSidecarExtensions = setOf(
    "txt", "srt", "vtt", "ass", "lrc", "ttml", "srv1", "srv2", "srv3",
    "jpg", "jpeg", "png", "webp", "gif", "part", "ytdl", "temp", "orig",
)

private fun describeTempFiles(dir: File): String =
    dir.listFiles().orEmpty()
        .sortedBy { it.name }
        .joinToString(",") { "${it.name}:${it.length()}" }
        .ifBlank { "<kosong>" }

private fun isYtDlpOutputFile(file: File): Boolean =
    file.isFile && file.length() > 0 &&
        file.name.startsWith("media.") &&
        file.extension.lowercase(Locale.US) !in YtDlpSidecarExtensions

private fun ytDlpManifestFiles(tempDir: File, manifest: File): List<File> {
    if (!manifest.isFile) return emptyList()
    val canonicalDir = runCatching { tempDir.canonicalFile }.getOrElse { tempDir.absoluteFile }
    return runCatching { manifest.readLines() }.getOrDefault(emptyList())
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .map { path -> File(path) }
        .filter { file ->
            val canonical = runCatching { file.canonicalFile }.getOrNull() ?: return@filter false
            canonical.parentFile == canonicalDir && isYtDlpOutputFile(canonical)
        }
}

// Downloads with yt-dlp into a private temp folder, then copies the result into
// Downloads/STREAMHUB through MediaStore. Merged downloads may arrive as
// separate video/audio parts and are muxed locally; Converted asks yt-dlp to
// extract and convert audio. The caller falls back to the native stream
// downloader when yt-dlp cannot start or fails.
private suspend fun downloadWithYtDlp(
    context: Context,
    videoId: String,
    fallbackTitle: String,
    resolvedTitle: String,
    choice: YouTubeDownloadChoice,
    onProgress: (Int) -> Unit,
): String {
    ensureYtDlpInitialized(context)
    val appContext = context.applicationContext
    val root = File(appContext.cacheDir, "ytdlp").apply { mkdirs() }
    val tempDir = File(root, "job_${System.nanoTime()}").apply { mkdirs() }
    try {
        val selector = ytDlpFormatSelector(choice)
        val template = if (choice is YouTubeDownloadChoice.Merged) {
            "media.%(format_id)s.%(ext)s"
        } else {
            "media.%(ext)s"
        }
        AppLog.info("download", "yt-dlp mulai video=$videoId pilihan=$choice selector=$selector")
        val request = YoutubeDLRequest("https://www.youtube.com/watch?v=$videoId")
        request.addOption("--ignore-config")
        request.addOption("--no-colors")
        request.addOption("--no-playlist")
        request.addOption("--newline")
        request.addOption("--no-warnings")
        request.addOption("--socket-timeout", 30)
        request.addOption("--retries", 10)
        request.addOption("--fragment-retries", 10)
        request.addOption("--no-mtime")
        request.addOption("-f", selector)
        if (choice is YouTubeDownloadChoice.Converted) {
            request.addOption("-x")
            request.addOption("--audio-format", choice.format)
            if (choice.bitrate > 0) request.addOption("--audio-quality", "${choice.bitrate}K")
        }
        ytDlpSortOrder(choice)?.let { request.addOption("-S", it) }
        request.addOption("-o", "${tempDir.absolutePath}/$template")
        val manifest = File(tempDir, "result.txt")
        request.addCommands(
            listOf("--print-to-file", "after_move:filepath", manifest.absolutePath),
        )
        val processId = "streamhub-$videoId-${System.nanoTime()}"
        val response = try {
            runInterruptible {
                YoutubeDL.getInstance().execute(request, processId) { progress, _, _ ->
                    if (progress.isFinite() && progress >= 0f) {
                        onProgress(progress.toInt().coerceIn(0, 99))
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            runCatching { YoutubeDL.getInstance().destroyProcessById(processId) }
            AppLog.warn("download", "yt-dlp dibatalkan video=$videoId")
            throw cancelled
        } catch (error: YoutubeDLException) {
            val detail = summarizeCommandError(error.message.orEmpty())
            AppLog.error(
                "download",
                "yt-dlp gagal video=$videoId detail=$detail",
                error.cause,
            )
            throw error
        } catch (error: Throwable) {
            if (error is CancellationException) {
                runCatching { YoutubeDL.getInstance().destroyProcessById(processId) }
                throw error
            }
            AppLog.error("download", "yt-dlp error video=$videoId", error)
            throw error
        }
        if (response.exitCode != 0) {
            val detail = summarizeCommandError(response.err.ifBlank { response.out })
            AppLog.error(
                "download",
                "yt-dlp keluar kode=${response.exitCode} video=$videoId detail=$detail",
            )
            throw IOException("yt-dlp keluar dengan kode ${response.exitCode}.")
        }
        AppLog.info("download", "yt-dlp selesai video=$videoId berkas=${describeTempFiles(tempDir)}")
        val downloaded = try {
            if (choice is YouTubeDownloadChoice.Merged) {
                val alreadyMerged = resolveMergedYtDlpOutput(tempDir, manifest)
                if (alreadyMerged != null) {
                    AppLog.info(
                        "download",
                        "yt-dlp sudah menggabungkan media=${alreadyMerged.name} ukuran=${alreadyMerged.length()}",
                    )
                    alreadyMerged
                } else {
                    mergeParts(tempDir)
                }
            } else {
                resolveYtDlpOutput(tempDir, manifest)
            }
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            AppLog.error(
                "download",
                "hasil yt-dlp tidak siap video=$videoId berkas=${describeTempFiles(tempDir)}",
                error,
            )
            throw error
        }
        val extension = downloaded.extension.lowercase(Locale.US).ifBlank { "mp4" }
        val title = resolvedTitle
            .ifBlank { fallbackTitle }
            .ifBlank { "video_$videoId" }
        val fileName =
            "${sanitizeFileName(title)}${qualityLabel(ytDlpFileNameSuffix(choice))}.$extension"
        val mimeType = mimeTypeForFileExtension(
            extension,
            choice is YouTubeDownloadChoice.AudioOnly || choice is YouTubeDownloadChoice.Converted,
        )
        copyFileToMediaStore(context, downloaded, fileName, mimeType, onProgress)
        onProgress(100)
        AppLog.info("download", "yt-dlp tersimpan video=$videoId file=$fileName ukuran=${downloaded.length()}")
        return fileName
    } finally {
        runCatching { tempDir.deleteRecursively() }
    }
}

internal fun resolveYtDlpOutput(tempDir: File, manifest: File): File {
    ytDlpManifestFiles(tempDir, manifest).lastOrNull()?.let { return it }
    return tempDir.listFiles().orEmpty()
        .filter { isYtDlpOutputFile(it) }
        .maxByOrNull { it.lastModified() }
        ?: throw IOException("File hasil unduhan yt-dlp tidak ditemukan.")
}

// Kasus khusus pilihan Merged: bila yt-dlp sendiri sudah menggabungkan video
// dan audio (nama berkas memuat "+"), berkas itu langsung dipakai. Bila masih
// terpisah, pemanggil memakai mergeParts.
internal fun resolveMergedYtDlpOutput(tempDir: File, manifest: File): File? {
    fun isMergedName(file: File): Boolean =
        file.name.startsWith("media.") &&
            file.name.substringBeforeLast('.').contains('+')
    ytDlpManifestFiles(tempDir, manifest).lastOrNull(::isMergedName)?.let { return it }
    return tempDir.listFiles().orEmpty()
        .filter { isYtDlpOutputFile(it) && isMergedName(it) }
        .maxByOrNull { it.lastModified() }
}

private suspend fun copyFileToMediaStore(
    context: Context,
    source: File,
    fileName: String,
    mimeType: String,
    onProgress: (Int) -> Unit,
) {
    val appContext = context.applicationContext
    val resolver = appContext.contentResolver
    val downloadLocation = "Download/${AppSettings.folder}"
    var itemUri: Uri? = null
    try {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(
                MediaStore.MediaColumns.RELATIVE_PATH,
                AppSettings.downloadPath,
            )
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        itemUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("Tidak dapat membuat file unduhan.")
        resolver.openOutputStream(itemUri)?.use { output ->
            source.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                val total = source.length()
                var written = 0L
                var lastPercent = -1
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = input.read(buffer)
                    if (read <= 0) break
                    output.write(buffer, 0, read)
                    written += read
                    if (total > 0) {
                        val percent = ((written * 100) / total).toInt().coerceIn(0, 99)
                        if (percent != lastPercent) {
                            lastPercent = percent
                            onProgress(percent)
                        }
                    }
                }
            }
        } ?: throw IOException("Tidak dapat membuka file unduhan.")
        resolver.update(
            itemUri,
            ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) },
            null,
            null,
        )
    } catch (error: Throwable) {
        runCatching { itemUri?.let { resolver.delete(it, null, null) } }
        if (error is CancellationException) throw error
        AppLog.error("download", "gagal menyalin ke MediaStore file=$fileName", error)
        throw if (error is DownloadException) {
            error
        } else {
            DownloadException("Tidak dapat menyimpan file ke $downloadLocation.", error)
        }
    }
}

// Downloads the selected YouTube stream into Downloads/STREAMHUB through
// MediaStore. Video-only and audio-only choices are saved as separate files;
// yt-dlp is the primary engine and the native stream downloader is the fallback.
private fun qualityLabel(suffix: String): String =
    suffix.trim('_').replace('_', ' ').let { if (it.isBlank()) "" else " ($it)" }

internal data class AudioConvertPlan(
    val extension: String,
    val arguments: List<String>,
)

internal fun audioConvertPlan(format: String, bitrate: Int): AudioConvertPlan {
    val normalized = format.trim().lowercase(Locale.US)
    val (extension, codec) = when (normalized) {
        "mp3" -> "mp3" to "libmp3lame"
        "m4a", "aac" -> "m4a" to "aac"
        "opus" -> "opus" to "libopus"
        "ogg", "vorbis" -> "ogg" to "libvorbis"
        "flac" -> "flac" to "flac"
        "wav" -> "wav" to "pcm_s16le"
        else -> throw IllegalArgumentException("Format audio tidak didukung: $format")
    }
    val arguments = ArrayList<String>()
    arguments.add("-vn")
    arguments.add("-c:a")
    arguments.add(codec)
    if (bitrate > 0 && normalized != "flac" && normalized != "wav") {
        arguments.add("-b:a")
        arguments.add("${bitrate}k")
    }
    if (extension == "m4a") {
        arguments.add("-movflags")
        arguments.add("+faststart")
    }
    return AudioConvertPlan(extension, arguments)
}

private suspend fun runBundledFfmpeg(
    context: Context,
    arguments: List<String>,
    label: String,
) {
    val appContext = context.applicationContext
    val libDir = File(appContext.noBackupFilesDir, "youtubedl-android/packages/ffmpeg/usr/lib")
    if (!libDir.isDirectory) {
        try {
            com.yausername.ffmpeg.FFmpeg.getInstance().init(appContext)
        } catch (error: Throwable) {
            AppLog.error("download", "FFmpeg init gagal label=$label", error)
            throw DownloadException("Gagal menyiapkan FFmpeg.", error)
        }
    }
    val binary = File(appContext.applicationInfo.nativeLibraryDir, "libffmpeg.so")
    if (!binary.isFile) {
        val error = IOException("FFmpeg tidak ditemukan.")
        AppLog.error("download", "FFmpeg tidak tersedia label=$label", error)
        throw DownloadException("Gagal menyiapkan FFmpeg.", error)
    }
    val command = listOf(
        binary.absolutePath,
        "-hide_banner",
        "-nostdin",
        "-y",
        "-loglevel",
        "error",
    ) + arguments
    AppLog.info("download", "FFmpeg mulai label=$label")
    var processRef: Process? = null
    var collected = ""
    val exitCode = try {
        runInterruptible {
            val builder = ProcessBuilder(command).redirectErrorStream(true)
            builder.environment()["LD_LIBRARY_PATH"] =
                libDir.absolutePath + ":" + appContext.applicationInfo.nativeLibraryDir
            val process = builder.start()
            processRef = process
            collected = process.inputStream.bufferedReader().use { it.readText() }
            process.waitFor()
        }
    } catch (cancelled: CancellationException) {
        runCatching { processRef?.destroy() }
        AppLog.warn("download", "FFmpeg dibatalkan label=$label")
        throw cancelled
    } catch (error: Throwable) {
        AppLog.error("download", "FFmpeg gagal dijalankan label=$label", error)
        throw DownloadException("Gagal memproses media di perangkat.", error)
    }
    if (exitCode != 0) {
        val detail = summarizeCommandError(collected)
        val error = IOException("FFmpeg keluar dengan kode $exitCode.")
        AppLog.error("download", "FFmpeg gagal label=$label kode=$exitCode detail=$detail", error)
        throw DownloadException("Gagal memproses media di perangkat.", error)
    }
    AppLog.info("download", "FFmpeg selesai label=$label")
}

private suspend fun writeNativeStreamToFile(
    url: String,
    output: File,
    onProgress: (Int) -> Unit,
) {
    val dataSource = YouTubeHttpDataSourceFactory(
        rangeParameterEnabled = false,
        rnParameterEnabled = true,
    ).createDataSource()
    try {
        val dataSpec = DataSpec(Uri.parse(url))
        val contentLength = dataSource.open(dataSpec)
        output.outputStream().buffered(64 * 1024).use { stream ->
            val buffer = ByteArray(64 * 1024)
            var written = 0L
            var lastPercent = -1
            while (true) {
                currentCoroutineContext().ensureActive()
                val read = dataSource.read(buffer, 0, buffer.size)
                if (read == C.RESULT_END_OF_INPUT) break
                if (read <= 0) continue
                stream.write(buffer, 0, read)
                written += read
                if (contentLength != C.LENGTH_UNSET.toLong() && contentLength > 0) {
                    val percent = ((written * 100) / contentLength).toInt().coerceIn(0, 100)
                    if (percent != lastPercent) {
                        lastPercent = percent
                        onProgress(percent)
                    }
                }
            }
        }
    } finally {
        runCatching { dataSource.close() }
    }
}

private fun mergedAudioChoice(
    resolved: ResolvedYouTubePlayback,
    choice: YouTubeDownloadChoice.Merged,
): YouTubeDownloadChoice.AudioOnly {
    val tracks = audioTracks(resolved.audioStreams)
    val stream = if (choice.audioItag != null) {
        tracks.firstOrNull { it.itag == choice.audioItag }
            ?: throw ExtractionException("Audio pilihan tidak tersedia untuk diunduh.")
    } else {
        val preferredMime = if (choice.format == YouTubeVideoFormat.VP9) "audio/webm" else "audio/mp4"
        tracks.firstOrNull { it.format?.mimeType == preferredMime }
            ?: tracks.firstOrNull()
            ?: throw ExtractionException("Audio untuk video ini tidak tersedia untuk diunduh.")
    }
    val extension = audioExtensionFor(stream.format?.mimeType.orEmpty())
    val kbps = (stream.bitrate / 1000).coerceAtLeast(0)
    return YouTubeDownloadChoice.AudioOnly(stream.itag, extension, kbps)
}

private suspend fun downloadNativeConverted(
    context: Context,
    videoId: String,
    fallbackTitle: String,
    resolved: ResolvedYouTubePlayback,
    choice: YouTubeDownloadChoice.Converted,
    onProgress: (Int) -> Unit,
): String {
    val plan = try {
        audioConvertPlan(choice.format, choice.bitrate)
    } catch (error: IllegalArgumentException) {
        throw DownloadException("Format audio tidak didukung.", error)
    }
    val audioChoice = adaptDownloadChoice(resolved, YouTubeDownloadChoice.AudioOnly())
    val target = resolveYouTubeDownloadStream(resolved, audioChoice)
    val appContext = context.applicationContext
    val root = File(appContext.cacheDir, "ytdlp").apply { mkdirs() }
    val tempDir = File(root, "native_audio_${System.nanoTime()}").apply { mkdirs() }
    try {
        val source = File(tempDir, "source.${target.extension}")
        AppLog.info("download", "fallback audio native mulai video=$videoId ext=${target.extension}")
        try {
            writeNativeStreamToFile(target.url, source) { percent ->
                onProgress((percent * 80) / 100)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            AppLog.error("download", "unduh audio native gagal video=$videoId", error)
            throw DownloadException("Gagal mengunduh audio. Periksa koneksi internet lalu coba lagi.", error)
        }
        if (!source.isFile || source.length() <= 0L) {
            throw DownloadException("File audio hasil unduhan kosong.")
        }
        val converted = File(tempDir, "converted.${plan.extension}")
        val arguments = ArrayList<String>()
        arguments.add("-i")
        arguments.add(source.absolutePath)
        arguments.addAll(plan.arguments)
        arguments.add(converted.absolutePath)
        AppLog.info(
            "download",
            "fallback konversi native video=$videoId format=${choice.format} bitrate=${choice.bitrate}",
        )
        runBundledFfmpeg(appContext, arguments, "audio-${choice.format}")
        if (!converted.isFile || converted.length() <= 0L) {
            throw IOException("Hasil konversi audio kosong.")
        }
        val title = resolved.title.ifBlank { fallbackTitle }.ifBlank { "video_$videoId" }
        val fileName =
            "${sanitizeFileName(title)}${qualityLabel(ytDlpFileNameSuffix(choice))}.${plan.extension}"
        val mimeType = mimeTypeForFileExtension(plan.extension, audioOnly = true)
        copyFileToMediaStore(context, converted, fileName, mimeType) { percent ->
            onProgress(80 + (percent * 20) / 100)
        }
        onProgress(100)
        AppLog.info(
            "download",
            "fallback audio native tersimpan video=$videoId file=$fileName ukuran=${converted.length()}",
        )
        return fileName
    } finally {
        runCatching { tempDir.deleteRecursively() }
    }
}

private suspend fun downloadNativeMerged(
    context: Context,
    videoId: String,
    fallbackTitle: String,
    resolved: ResolvedYouTubePlayback,
    choice: YouTubeDownloadChoice.Merged,
    onProgress: (Int) -> Unit,
): String {
    val videoTarget = resolveYouTubeDownloadStream(
        resolved,
        YouTubeDownloadChoice.VideoOnly(choice.height, choice.videoItag, choice.format),
    )
    val audioTarget = resolveYouTubeDownloadStream(resolved, mergedAudioChoice(resolved, choice))
    val appContext = context.applicationContext
    val root = File(appContext.cacheDir, "ytdlp").apply { mkdirs() }
    val tempDir = File(root, "native_merge_${System.nanoTime()}").apply { mkdirs() }
    try {
        val videoFile = File(tempDir, "media.video.${videoTarget.extension}")
        val audioFile = File(tempDir, "media.audio.${audioTarget.extension}")
        AppLog.info(
            "download",
            "fallback merge native mulai video=$videoId videoExt=${videoTarget.extension} audioExt=${audioTarget.extension}",
        )
        try {
            writeNativeStreamToFile(videoTarget.url, videoFile) { percent ->
                onProgress((percent * 65) / 100)
            }
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            AppLog.error("download", "unduh bagian video native gagal video=$videoId", error)
            throw error
        }
        try {
            writeNativeStreamToFile(audioTarget.url, audioFile) { percent ->
                onProgress(65 + (percent * 20) / 100)
            }
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            AppLog.error("download", "unduh bagian audio native gagal video=$videoId", error)
            throw error
        }
        if (videoFile.length() <= 0L || audioFile.length() <= 0L) {
            throw IOException("Berkas bagian video atau audio kosong.")
        }
        val merged = try {
            mergeParts(tempDir)
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            AppLog.warn(
                "download",
                "MediaMuxer gagal, mencoba FFmpeg video=$videoId",
                error,
            )
            val extension = if (choice.format == YouTubeVideoFormat.VP9) {
                "webm"
            } else if (videoTarget.extension == "webm") {
                "webm"
            } else {
                "mp4"
            }
            val ffmpegOutput = File(tempDir, "ffmpeg_merged.$extension")
            val arguments = ArrayList<String>()
            arguments.add("-i")
            arguments.add(videoFile.absolutePath)
            arguments.add("-i")
            arguments.add(audioFile.absolutePath)
            arguments.add("-map")
            arguments.add("0:v:0")
            arguments.add("-map")
            arguments.add("1:a:0")
            arguments.add("-c")
            arguments.add("copy")
            if (extension == "mp4") {
                arguments.add("-movflags")
                arguments.add("+faststart")
            }
            arguments.add(ffmpegOutput.absolutePath)
            runBundledFfmpeg(appContext, arguments, "merge-$videoId")
            if (!ffmpegOutput.isFile || ffmpegOutput.length() <= 0L) {
                throw IOException("Hasil penggabungan FFmpeg kosong.")
            }
            ffmpegOutput
        }
        val extension = if (merged.extension.equals("webm", ignoreCase = true)) "webm" else "mp4"
        val title = resolved.title.ifBlank { fallbackTitle }.ifBlank { "video_$videoId" }
        val fileName =
            "${sanitizeFileName(title)}${qualityLabel(ytDlpFileNameSuffix(choice))}.$extension"
        val mimeType = mimeTypeForFileExtension(extension, audioOnly = false)
        copyFileToMediaStore(context, merged, fileName, mimeType) { percent ->
            onProgress(85 + (percent * 15) / 100)
        }
        onProgress(100)
        AppLog.info(
            "download",
            "fallback merge native tersimpan video=$videoId file=$fileName ukuran=${merged.length()}",
        )
        return fileName
    } finally {
        runCatching { tempDir.deleteRecursively() }
    }
}

// Semua unduhan lewat sini supaya tercatat di daftar dan notifikasi.
@UnstableApi
internal suspend fun downloadYouTubeVideo(
    context: Context,
    videoId: String,
    fallbackTitle: String,
    preferredHeight: Int? = null,
    choice: YouTubeDownloadChoice = YouTubeDownloadChoice.VideoWithAudio(preferredHeight),
    onProgress: (Int) -> Unit = {},
): String {
    val id = DownloadTracker.start(context.applicationContext, fallbackTitle.ifBlank { videoId })
    var fileName: String? = null
    var failureMessage: String? = null
    try {
        val saved = DownloadTracker.slots.withPermit {
            downloadYouTubeVideoFile(context, videoId, fallbackTitle, preferredHeight, choice) { percent ->
                DownloadTracker.progress(id, percent)
                onProgress(percent)
            }
        }
        fileName = saved
        return saved
    } catch (cancelled: CancellationException) {
        failureMessage = "Dibatalkan"
        throw cancelled
    } catch (error: Throwable) {
        failureMessage = youtubePlaybackErrorMessage(error)
        AppLog.error(
            "download",
            "unduhan gagal video=$videoId pilihan=$choice pesan=$failureMessage",
            error,
        )
        throw error
    } finally {
        DownloadTracker.finish(id, fileName, failureMessage)
    }
}

@UnstableApi
private suspend fun downloadYouTubeVideoFile(
    context: Context,
    videoId: String,
    fallbackTitle: String,
    preferredHeight: Int? = null,
    choice: YouTubeDownloadChoice = YouTubeDownloadChoice.VideoWithAudio(preferredHeight),
    onProgress: (Int) -> Unit = {},
): String = withContext(Dispatchers.IO) {
    val resolved = try {
        YouTubeStreamResolver.resolve(videoId)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Throwable) {
        AppLog.warn("download", "resolusi awal gagal video=$videoId", error)
        null
    }
    val adapted = resolved?.let { adaptDownloadChoice(it, choice) } ?: choice
    var ytDlpFailure: Throwable? = null
    val ytDlpFileName = try {
        downloadWithYtDlp(
            context = context,
            videoId = videoId,
            fallbackTitle = fallbackTitle,
            resolvedTitle = resolved?.title.orEmpty(),
            choice = adapted,
            onProgress = onProgress,
        )
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Throwable) {
        ytDlpFailure = error
        AppLog.warn(
            "download",
            "yt-dlp gagal, mencoba pengunduh cadangan video=$videoId pilihan=$adapted",
            error.cause ?: error,
        )
        null
    }
    if (ytDlpFileName != null) return@withContext ytDlpFileName
    val actualResolved = try {
        resolved ?: YouTubeStreamResolver.resolve(videoId)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Throwable) {
        AppLog.error("download", "resolusi cadangan gagal video=$videoId", error)
        throw DownloadException("Gagal memuat video untuk diunduh.", ytDlpFailure ?: error)
    }
    val effectiveChoice = try {
        adaptDownloadChoice(actualResolved, choice)
    } catch (error: Throwable) {
        AppLog.warn("download", "penyesuaian kualitas gagal video=$videoId", error)
        choice
    }
    when (effectiveChoice) {
        is YouTubeDownloadChoice.Converted -> {
            return@withContext try {
                downloadNativeConverted(
                    context = context,
                    videoId = videoId,
                    fallbackTitle = fallbackTitle,
                    resolved = actualResolved,
                    choice = effectiveChoice,
                    onProgress = onProgress,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                AppLog.error("download", "fallback konversi native gagal video=$videoId", error)
                if (error is DownloadException) throw error
                val message = (error as? ExtractionException)?.message
                    ?.takeIf { it.isNotBlank() }
                    ?: "Gagal mengonversi audio di perangkat ini."
                throw DownloadException(message, ytDlpFailure ?: error)
            }
        }
        is YouTubeDownloadChoice.Merged -> {
            try {
                return@withContext downloadNativeMerged(
                    context = context,
                    videoId = videoId,
                    fallbackTitle = fallbackTitle,
                    resolved = actualResolved,
                    choice = effectiveChoice,
                    onProgress = onProgress,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                AppLog.error("download", "fallback merge native gagal video=$videoId", error)
                // Pilihan dari daftar tidak boleh diganti diam-diam. Preferensi
                // (kualitas cepat) boleh turun ke stream gabungan.
                if (choice is YouTubeDownloadChoice.Merged && choice.videoItag != null) {
                    val message = (error as? ExtractionException)?.message
                        ?.takeIf { it.isNotBlank() }
                        ?: "Gagal mengunduh dan menggabungkan video di perangkat ini."
                    throw DownloadException(message, ytDlpFailure ?: error)
                }
                AppLog.warn("download", "preferensi kualitas turun ke stream gabungan video=$videoId")
            }
        }
        else -> Unit
    }
    val fallbackChoice = when (effectiveChoice) {
        is YouTubeDownloadChoice.Merged -> YouTubeDownloadChoice.VideoWithAudio()
        else -> effectiveChoice
    }
    try {
        downloadWithNativeStream(context, videoId, fallbackTitle, actualResolved, fallbackChoice, onProgress)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Throwable) {
        AppLog.error("download", "unduhan native gagal video=$videoId pilihan=$fallbackChoice", error)
        if (error is DownloadException) throw error
        if (ytDlpFailure != null) {
            throw DownloadException("Gagal mengunduh video. Coba lagi atau periksa koneksi internet.", error)
        }
        throw error
    }
}

@UnstableApi
private suspend fun downloadWithNativeStream(
    context: Context,
    videoId: String,
    fallbackTitle: String,
    resolved: ResolvedYouTubePlayback,
    choice: YouTubeDownloadChoice,
    onProgress: (Int) -> Unit,
): String {
    val target = resolveYouTubeDownloadStream(resolved, choice)
    val streamUrl = target.url

    val title = resolved.title.ifBlank { fallbackTitle }.ifBlank { "video_$videoId" }
    val fileName =
        "${sanitizeFileName(title)}${qualityLabel(target.fileNameSuffix)}.${target.extension}"
    val mimeType = target.mimeType
    val downloadLocation = "Download/${AppSettings.folder}"
    AppLog.info(
        "download",
        "unduhan native mulai video=$videoId pilihan=$choice ekstensi=${target.extension}",
    )

    val resolver = context.applicationContext.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
        put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
        put(
            MediaStore.MediaColumns.RELATIVE_PATH,
            AppSettings.downloadPath,
        )
        put(MediaStore.MediaColumns.IS_PENDING, 1)
    }
    val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
    val itemUri = try {
        resolver.insert(collection, values)
    } catch (error: Throwable) {
        AppLog.error("download", "gagal membuat entri MediaStore file=$fileName", error)
        throw DownloadException("Tidak dapat menyimpan file ke $downloadLocation.", error)
    } ?: throw DownloadException("Tidak dapat menyimpan file ke $downloadLocation.")

    var savedBytes = 0L
    return try {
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
                    currentCoroutineContext().ensureActive()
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
                savedBytes = written
            } finally {
                runCatching { dataSource.close() }
            }
        } ?: throw DownloadException("Tidak dapat menyimpan file ke $downloadLocation.")
        val done = ContentValues().apply {
            put(MediaStore.MediaColumns.IS_PENDING, 0)
        }
        try {
            resolver.update(itemUri, done, null, null)
        } catch (error: Exception) {
            AppLog.error("download", "gagal finalisasi file MediaStore file=$fileName", error)
            throw DownloadException("Tidak dapat menyimpan file ke $downloadLocation.", error)
        }
        onProgress(100)
        AppLog.info("download", "unduhan native tersimpan video=$videoId file=$fileName ukuran=$savedBytes")
        fileName
    } catch (error: Throwable) {
        runCatching { resolver.delete(itemUri, null, null) }
        if (error is CancellationException) throw error
        if (error is DownloadException) throw error
        if (error is androidx.media3.datasource.HttpDataSource.HttpDataSourceException) throw error
        AppLog.error("download", "gagal menulis file MediaStore file=$fileName", error)
        throw DownloadException("Tidak dapat menyimpan file ke $downloadLocation.", error)
    }
}
