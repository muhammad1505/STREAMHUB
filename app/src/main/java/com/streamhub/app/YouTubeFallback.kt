package com.streamhub.app

import org.json.JSONObject
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.ExtractionException
import org.schabi.newpipe.extractor.services.youtube.ItagItem
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.VideoStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.GZIPInputStream

// Client IOS_PRODUCER masih melayani video made-for-kids yang ditolak client
// VISIONOS di NewPipeExtractor v0.27.1. Client ini hanya memberi H.264 hingga
// 1080p dan AAC dengan URL biasa (tanpa signatureCipher), jadi stream diputar
// sebagai progressive lalu digabung Media3.
internal object YouTubeIosFallbackResolver {
    private const val PLAYER_URL = "https://www.youtube.com/youtubei/v1/player?prettyPrint=false"
    private const val CLIENT_NAME = "IOS_PRODUCER"
    private const val CLIENT_VERSION = "0.147.945"
    private const val DEVICE_MODEL = "iPhone16,2"
    private const val OS_VERSION = "18.3.2.22D82"
    private const val USER_AGENT =
        "com.google.ios.youtubeproducer/0.147.945 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)"

    fun resolve(videoId: String): ResolvedYouTubePlayback {
        val body = JSONObject().apply {
            put(
                "context",
                JSONObject().apply {
                    put(
                        "client",
                        JSONObject().apply {
                            put("clientName", CLIENT_NAME)
                            put("clientVersion", CLIENT_VERSION)
                            put("clientScreen", "WATCH")
                            put("deviceMake", "Apple")
                            put("deviceModel", DEVICE_MODEL)
                            put("osName", "iPhone")
                            put("osVersion", OS_VERSION)
                            put("platform", "MOBILE")
                            put("hl", "id")
                            put("gl", "ID")
                        },
                    )
                },
            )
            put("videoId", videoId)
            put("contentCheckOk", true)
            put("racyCheckOk", true)
        }.toString()

        val raw = postPlayer(body)
        return try {
            parseIosProducerPlayerResponse(raw)
        } catch (error: ContentNotAvailableException) {
            throw error
        } catch (error: ExtractionException) {
            throw error
        } catch (error: Exception) {
            AppLog.warn("playback", "gagal membaca stream cadangan video=$videoId", error)
            throw ExtractionException("Gagal membaca stream cadangan YouTube.", error)
        }
    }

    private fun postPlayer(body: String): String {
        val connection = (URL(PLAYER_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 20_000
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("X-Goog-Api-Format-Version", "2")
            setRequestProperty("Accept-Encoding", "gzip")
        }
        try {
            val bytes = body.toByteArray(Charsets.UTF_8)
            connection.setFixedLengthStreamingMode(bytes.size)
            connection.outputStream.use { it.write(bytes) }
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("YouTube HTTP $code")
            return connection.inputStream.use { stream ->
                val decoded = if (connection.contentEncoding.orEmpty().contains("gzip", true)) {
                    GZIPInputStream(stream)
                } else {
                    stream
                }
                decoded.bufferedReader(Charsets.UTF_8).use { it.readText() }
            }
        } finally {
            connection.disconnect()
        }
    }
}

internal fun parseIosProducerPlayerResponse(json: String): ResolvedYouTubePlayback {
    val root = JSONObject(json)
    val statusObject = root.optJSONObject("playabilityStatus")
    val status = statusObject?.optString("status").orEmpty()
    if (!status.equals("OK", ignoreCase = true)) {
        val reason = statusObject?.optString("reason").orEmpty()
        throw ContentNotAvailableException("Got error $status: \"$reason\"")
    }

    val streamingData = root.optJSONObject("streamingData")
        ?: throw ExtractionException("Stream YouTube tidak tersedia.")
    val muxedStreams = ArrayList<VideoStream>()
    val videoOnlyStreams = ArrayList<VideoStream>()
    val audioStreams = ArrayList<AudioStream>()

    val formats = streamingData.optJSONArray("formats")
    if (formats != null) {
        for (index in 0 until formats.length()) {
            val obj = formats.optJSONObject(index) ?: continue
            when (val stream = parseFormat(obj, isVideoOnly = false)) {
                is ParsedFormat.Video -> muxedStreams.add(stream.stream)
                is ParsedFormat.Audio -> audioStreams.add(stream.stream)
                null -> Unit
            }
        }
    }
    val adaptiveFormats = streamingData.optJSONArray("adaptiveFormats")
    if (adaptiveFormats != null) {
        for (index in 0 until adaptiveFormats.length()) {
            val obj = adaptiveFormats.optJSONObject(index) ?: continue
            when (val stream = parseFormat(obj, isVideoOnly = true)) {
                is ParsedFormat.Video -> {
                    if (stream.stream.isVideoOnly) videoOnlyStreams.add(stream.stream)
                    else muxedStreams.add(stream.stream)
                }
                is ParsedFormat.Audio -> audioStreams.add(stream.stream)
                null -> Unit
            }
        }
    }

    val hasMuxed = pickMuxedVideo(muxedStreams.map { it.toTrackOption() }) != null
    val hasSplit = pickVideoOnly(videoOnlyStreams.map { it.toTrackOption() }) != null &&
        pickAudio(audioStreams.map { it.toTrackOption() }) != null
    if (!hasMuxed && !hasSplit) {
        throw ExtractionException("Tidak ada stream YouTube yang dapat diputar.")
    }

    val details = root.optJSONObject("videoDetails")
    return ResolvedYouTubePlayback(
        title = details?.optString("title").orEmpty(),
        uploader = details?.optString("author").orEmpty(),
        description = cleanYouTubeDescription(details?.optString("shortDescription").orEmpty()),
        durationSeconds = details?.optString("lengthSeconds").orEmpty().toLongOrNull() ?: 0L,
        viewCount = details?.optString("viewCount").orEmpty().toLongOrNull() ?: 0L,
        likeCount = -1L,
        muxedStreams = muxedStreams,
        videoOnlyStreams = videoOnlyStreams,
        audioStreams = audioStreams,
        subtitles = emptyList(),
        progressiveOnly = true,
    )
}

private sealed interface ParsedFormat {
    data class Video(val stream: VideoStream) : ParsedFormat
    data class Audio(val stream: AudioStream) : ParsedFormat
}

private val CodecPattern = Regex("codecs=\"([^\"]+)\"")
private val BaseMimePattern = Regex("^[^;]+")

private fun parseFormat(obj: JSONObject, isVideoOnly: Boolean): ParsedFormat? {
    val streamUrl = obj.optString("url").trim()
    if (streamUrl.isEmpty()) return null
    val itag = obj.optInt("itag", -1)
    if (itag < 0) return null
    val fullMime = obj.optString("mimeType")
    val baseMime = BaseMimePattern.find(fullMime)?.value?.trim().orEmpty()
    val codec = CodecPattern.find(fullMime)?.groupValues?.getOrNull(1)
    val bitrate = obj.optInt("bitrate", 0)
    val format = mediaFormatForMime(baseMime)
    val item = buildItagItem(itag, format, video = baseMime.startsWith("video/"))
    item.setBitrate(bitrate)
    item.setCodec(codec)
    item.setQuality(obj.optString("quality"))
    item.setContentLength(obj.optString("contentLength").toLongOrNull() ?: 0L)
    item.setApproxDurationMs(obj.optString("approxDurationMs").toLongOrNull() ?: 0L)
    obj.optJSONObject("initRange")?.let { range ->
        item.setInitStart(range.optString("start").toIntOrNull() ?: 0)
        item.setInitEnd(range.optString("end").toIntOrNull() ?: 0)
    }
    obj.optJSONObject("indexRange")?.let { range ->
        item.setIndexStart(range.optString("start").toIntOrNull() ?: 0)
        item.setIndexEnd(range.optString("end").toIntOrNull() ?: 0)
    }

    if (baseMime.startsWith("video/")) {
        val height = obj.optInt("height", 0)
        val width = obj.optInt("width", 0)
        item.setHeight(height)
        item.setWidth(width)
        item.setFps(obj.optInt("fps", 0))
        val qualityLabel = obj.optString("qualityLabel").ifBlank { "${height}p" }
        item.resolutionString = qualityLabel
        val stream = VideoStream.Builder()
            .setId(itag.toString())
            .setContent(streamUrl, true)
            .setMediaFormat(format)
            .setDeliveryMethod(DeliveryMethod.PROGRESSIVE_HTTP)
            .setIsVideoOnly(isVideoOnly)
            .setResolution(qualityLabel)
            .setItagItem(item)
            .build()
        return ParsedFormat.Video(stream)
    }
    if (baseMime.startsWith("audio/")) {
        item.setSampleRate(obj.optInt("audioSampleRate", 0))
        item.setAudioChannels(obj.optInt("audioChannels", 0))
        val stream = AudioStream.Builder()
            .setId(itag.toString())
            .setContent(streamUrl, true)
            .setMediaFormat(format)
            .setDeliveryMethod(DeliveryMethod.PROGRESSIVE_HTTP)
            .setAverageBitrate(bitrate)
            .setItagItem(item)
            .build()
        return ParsedFormat.Audio(stream)
    }
    return null
}

private fun buildItagItem(itag: Int, format: MediaFormat, video: Boolean): ItagItem {
    val type = if (video) ItagItem.ItagType.VIDEO_ONLY else ItagItem.ItagType.AUDIO
    return runCatching { ItagItem(ItagItem.getItag(itag)) }
        .getOrNull()
        ?: ItagItem(itag, type, format, "")
}

private fun mediaFormatForMime(baseMime: String): MediaFormat = when (baseMime) {
    "video/mp4" -> MediaFormat.MPEG_4
    "video/webm" -> MediaFormat.WEBM
    "video/3gpp" -> MediaFormat.v3GPP
    "audio/mp4" -> MediaFormat.M4A
    "audio/webm" -> MediaFormat.WEBMA_OPUS
    "audio/mpeg" -> MediaFormat.MP3
    else -> if (baseMime.startsWith("video/")) MediaFormat.MPEG_4 else MediaFormat.M4A
}
