package com.streamhub.app

import kotlinx.coroutines.sync.withPermit
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.exceptions.ExtractionException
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

internal sealed interface YouTubeDownloadChoice {
    data class VideoWithAudio(val height: Int? = null) : YouTubeDownloadChoice
    data class VideoOnly(val height: Int) : YouTubeDownloadChoice
    data class AudioOnly(val itag: Int? = null) : YouTubeDownloadChoice

    // Video H.264 + audio M4A yang digabung di perangkat (HD bersuara).
    data class Merged(val height: Int) : YouTubeDownloadChoice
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
    val muxedMax = resolved.muxedStreams.maxOfOrNull { it.height } ?: 0
    if (resolved.audioStreams.any { it.format?.mimeType == "audio/mp4" }) {
        resolved.videoOnlyStreams
            .filter {
                it.content.orEmpty().isNotBlank() && it.height > muxedMax && it.height <= 1080 &&
                    it.format?.mimeType == "video/mp4" && it.codec?.startsWith("avc1") != false
            }
            .map { it.height }
            .distinct()
            .sortedDescending()
            .forEach { height ->
                options.add(
                    YouTubeDownloadOption(
                        choice = YouTubeDownloadChoice.Merged(height),
                        label = "${height}p",
                        detail = "Video + audio • MP4",
                    ),
                )
            }
    }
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
    is YouTubeDownloadChoice.Merged -> throw ExtractionException("Kualitas ini hanya bisa diunduh lewat yt-dlp.")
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

internal fun ytDlpFormatSelector(choice: YouTubeDownloadChoice): String = when (choice) {
    is YouTubeDownloadChoice.Merged ->
        "bestvideo[height<=${choice.height}][vcodec^=avc1][ext=mp4],bestaudio[ext=m4a]"
    is YouTubeDownloadChoice.VideoWithAudio -> {
        val height = choice.height
        if (height != null) {
            "best[height<=$height][ext=mp4]/best[height<=$height]/best[ext=mp4]/best"
        } else {
            "best[ext=mp4]/best"
        }
    }
    is YouTubeDownloadChoice.VideoOnly -> {
        val height = choice.height
        "bestvideo[height<=$height][ext=mp4]/bestvideo[height<=$height]/bestvideo"
    }
    is YouTubeDownloadChoice.AudioOnly -> {
        val itag = choice.itag
        if (itag != null) {
            "bestaudio[format_id=$itag]/bestaudio[ext=m4a]/bestaudio"
        } else {
            "bestaudio[ext=m4a]/bestaudio"
        }
    }
}

private fun ytDlpFileNameSuffix(choice: YouTubeDownloadChoice): String = when (choice) {
    is YouTubeDownloadChoice.VideoWithAudio -> ""
    is YouTubeDownloadChoice.VideoOnly -> "_${choice.height}p_tanpa_suara"
    is YouTubeDownloadChoice.AudioOnly -> "_audio"
    is YouTubeDownloadChoice.Merged -> "_${choice.height}p"
}

private fun mimeTypeForFileExtension(extension: String, audioOnly: Boolean): String {
    val lower = extension.lowercase(Locale.US)
    if (audioOnly) {
        return when (lower) {
            "webm" -> "audio/webm"
            "mp3" -> "audio/mpeg"
            "opus" -> "audio/opus"
            "ogg" -> "audio/ogg"
            "flac" -> "audio/flac"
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
            installBundledYtDlpEngine(context)
            YoutubeDL.getInstance().init(context.applicationContext)
            ytDlpInitialized.set(true)
        }
    }
}

// Downloads with yt-dlp into a private temp folder, then copies the result into
// Downloads/STREAMHUB through MediaStore. The bundled yt-dlp has no ffmpeg, so
// format selection stays on single-file streams (muxed video+audio, video-only,
// or audio-only); the caller falls back to the native stream downloader when
// yt-dlp cannot start or fails.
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
        request.addOption("-f", ytDlpFormatSelector(choice))
        val template = if (choice is YouTubeDownloadChoice.Merged) "media.%(format_id)s.%(ext)s" else "media.%(ext)s"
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
            throw cancelled
        }
        if (response.exitCode != 0) {
            throw IOException("yt-dlp gagal mengunduh video.")
        }
        val downloaded = if (choice is YouTubeDownloadChoice.Merged) {
            mergeParts(tempDir)
        } else {
            resolveYtDlpOutput(tempDir, manifest)
        }
        val extension = downloaded.extension.lowercase(Locale.US).ifBlank { "mp4" }
        val title = resolvedTitle
            .ifBlank { fallbackTitle }
            .ifBlank { "video_$videoId" }
        val fileName =
            "${sanitizeFileName(title)}${qualityLabel(ytDlpFileNameSuffix(choice))}.$extension"
        val mimeType = mimeTypeForFileExtension(extension, choice is YouTubeDownloadChoice.AudioOnly)
        copyFileToMediaStore(context, downloaded, fileName, mimeType, onProgress)
        onProgress(100)
        return fileName
    } finally {
        runCatching { tempDir.deleteRecursively() }
    }
}

private fun resolveYtDlpOutput(tempDir: File, manifest: File): File {
    val sidecarExtensions = setOf(
        "txt", "srt", "vtt", "ass", "lrc", "ttml", "srv1", "srv2", "srv3",
        "jpg", "jpeg", "png", "webp", "gif", "part", "ytdl",
    )
    val fromManifest = manifest.takeIf { it.isFile }
        ?.readLines()
        ?.map { it.trim() }
        ?.lastOrNull { line ->
            line.isNotEmpty() &&
                line.substringAfterLast('.', "").lowercase(Locale.US) !in sidecarExtensions
        }
        ?.let { path -> File(path).takeIf { file ->
            file.isFile && file.length() > 0 &&
                file.canonicalFile.parentFile == tempDir.canonicalFile &&
                file.name.startsWith("media.")
        } }
    if (fromManifest != null) return fromManifest
    return tempDir.listFiles()
        ?.filter { file ->
            file.isFile && file.length() > 0 && file.name.startsWith("media.") &&
                !file.name.endsWith(".part") && !file.name.endsWith(".ytdl")
        }
        ?.maxByOrNull { it.lastModified() }
        ?: throw IOException("File hasil unduhan yt-dlp tidak ditemukan.")
}

private suspend fun copyFileToMediaStore(
    context: Context,
    source: File,
    fileName: String,
    mimeType: String,
    onProgress: (Int) -> Unit,
) {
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
    val itemUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        ?: throw IOException("Tidak dapat membuat file unduhan.")
    try {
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
        runCatching { resolver.delete(itemUri, null, null) }
        throw error
    }
}

// Downloads the selected YouTube stream into Downloads/STREAMHUB through
// MediaStore. Video-only and audio-only choices are saved as separate files;
// yt-dlp is the primary engine and the native stream downloader is the fallback.
private fun qualityLabel(suffix: String): String =
    suffix.trim('_').replace('_', ' ').let { if (it.isBlank()) "" else " ($it)" }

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
    try {
        val saved = DownloadTracker.slots.withPermit {
            downloadYouTubeVideoFile(context, videoId, fallbackTitle, preferredHeight, choice) { percent ->
                DownloadTracker.progress(id, percent)
                onProgress(percent)
            }
        }
        fileName = saved
        return saved
    } finally {
        DownloadTracker.finish(id, fileName)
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
    } catch (_: Throwable) {
        null
    }
    val ytDlpFileName = try {
        downloadWithYtDlp(
            context = context,
            videoId = videoId,
            fallbackTitle = fallbackTitle,
            resolvedTitle = resolved?.title.orEmpty(),
            choice = choice,
            onProgress = onProgress,
        )
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Throwable) {
        android.util.Log.w("StreamHub", "yt-dlp gagal, pakai pengunduh cadangan", error)
        if (choice is YouTubeDownloadChoice.Merged) throw IOException("yt-dlp gagal mengunduh video.", error)
        null
    }
    if (ytDlpFileName != null) return@withContext ytDlpFileName
    val actualResolved = resolved ?: YouTubeStreamResolver.resolve(videoId)
    downloadWithNativeStream(context, videoId, fallbackTitle, actualResolved, choice, onProgress)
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
