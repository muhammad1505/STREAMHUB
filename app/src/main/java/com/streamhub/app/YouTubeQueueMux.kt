package com.streamhub.app

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.util.Locale

// Membuat tombol next/previous PlayerView aktif untuk antrean playlist.
@UnstableApi
internal class QueuePlayer(
    player: Player,
    private val nextAction: () -> (() -> Unit)?,
    private val previousAction: () -> (() -> Unit)?,
) : ForwardingPlayer(player) {
    override fun getAvailableCommands(): Player.Commands = super.getAvailableCommands()
        .buildUpon()
        .addIf(Player.COMMAND_SEEK_TO_NEXT, nextAction() != null)
        .addIf(Player.COMMAND_SEEK_TO_PREVIOUS, previousAction() != null)
        .build()

    override fun isCommandAvailable(command: Int): Boolean =
        getAvailableCommands().contains(command)

    override fun seekToNext() {
        nextAction()?.invoke() ?: super.seekToNext()
    }

    override fun seekToPrevious() {
        previousAction()?.invoke() ?: super.seekToPrevious()
    }
}

// Gabungkan video-only dan audio hasil yt-dlp tanpa FFmpeg: VP9 + Opus menjadi
// WebM, H.264/AV1 + AAC menjadi MP4. FFmpeg dipakai sebagai cadangan oleh
// pemanggil bila MediaMuxer tidak mendukung salah satu trek.
internal fun mergeParts(dir: File): File {
    val parts = dir.listFiles().orEmpty()
        .filter {
            it.isFile && it.length() > 0 && it.name.startsWith("media.") &&
                it.extension.lowercase(Locale.US) in setOf("mp4", "m4a", "webm")
        }
        .sortedBy { it.name }
    if (parts.isEmpty()) {
        AppLog.error("merge", "tidak ada bagian media di folder kerja")
        throw IOException("Berkas bagian video/audio tidak ditemukan.")
    }
    AppLog.info(
        "merge",
        "mulai bagian=${parts.joinToString(",") { "${it.name}:${it.length()}" }}",
    )
    val extractors = ArrayList<MediaExtractor>()
    var muxer: MediaMuxer? = null
    try {
        var video: MediaPart? = null
        var audio: MediaPart? = null
        parts.forEach { file ->
            if (video != null && audio != null) return@forEach
            val probe = MediaExtractor().also { extractors.add(it) }
            try {
                probe.setDataSource(file.absolutePath)
            } catch (error: Throwable) {
                AppLog.warn("merge", "gagal membaca ${file.name} ukuran=${file.length()}", error)
                return@forEach
            }
            var videoTrack = -1
            var audioTrack = -1
            var videoFormat: MediaFormat? = null
            var audioFormat: MediaFormat? = null
            for (index in 0 until probe.trackCount) {
                val format = runCatching { probe.getTrackFormat(index) }.getOrNull() ?: continue
                val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                if (video == null && videoTrack < 0 && mime.startsWith("video/")) {
                    videoTrack = index
                    videoFormat = format
                } else if (audio == null && audioTrack < 0 && mime.startsWith("audio/")) {
                    audioTrack = index
                    audioFormat = format
                }
            }
            var probeUsed = false
            if (video == null && videoTrack >= 0 && videoFormat != null) {
                probe.selectTrack(videoTrack)
                video = MediaPart(probe, videoTrack, videoFormat)
                probeUsed = true
            }
            if (audio == null && audioTrack >= 0 && audioFormat != null) {
                if (!probeUsed) {
                    probe.selectTrack(audioTrack)
                    audio = MediaPart(probe, audioTrack, audioFormat)
                } else {
                    // Satu berkas memuat video dan audio sekaligus: beri extractor
                    // terpisah untuk trek audio agar indeks sampel tidak tercampur.
                    val extra = MediaExtractor().also { extractors.add(it) }
                    try {
                        extra.setDataSource(file.absolutePath)
                        extra.selectTrack(audioTrack)
                        audio = MediaPart(extra, audioTrack, audioFormat)
                    } catch (error: Throwable) {
                        AppLog.warn("merge", "gagal membaca trek audio ${file.name}", error)
                    }
                }
            }
        }
        val videoPart = video ?: throw IOException("Bagian video tidak terunduh.")
        val audioPart = audio ?: throw IOException("Bagian audio tidak terunduh.")
        val videoMime = videoPart.format.getString(MediaFormat.KEY_MIME).orEmpty()
        val webm = videoMime == MediaFormat.MIMETYPE_VIDEO_VP9 ||
            videoMime == "video/x-vnd.on2.vp8" ||
            videoMime.contains("webm", ignoreCase = true)
        val output = File(dir, if (webm) "merged.webm" else "merged.mp4")
        runCatching { if (output.exists()) output.delete() }
        val writer = MediaMuxer(
            output.absolutePath,
            if (webm) {
                MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM
            } else {
                MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
            },
        ).also { muxer = it }
        val videoOutputTrack = writer.addTrack(videoPart.format)
        val audioOutputTrack = writer.addTrack(audioPart.format)
        val inputs = listOf(
            videoPart to videoOutputTrack,
            audioPart to audioOutputTrack,
        )
        writer.start()
        val maxBufferBytes = 32L * 1024 * 1024
        var buffer = ByteBuffer.allocateDirect(2 * 1024 * 1024)
        val info = MediaCodec.BufferInfo()
        val exhausted = HashSet<MediaPart>()
        var samples = 0
        // Sampel ditulis berselang-seling menurut waktu. Kalau semua video ditulis
        // dulu, penulis WebM menahannya di memori sampai audio datang.
        while (true) {
            val active = inputs.filter { (part, _) ->
                part !in exhausted && part.extractor.sampleTrackIndex >= 0
            }
            if (active.isEmpty()) break
            val (part, outputTrack) = active.minByOrNull { (part, _) ->
                part.extractor.sampleTime
            } ?: break
            val extractor = part.extractor
            val sampleSize = runCatching { extractor.getSampleSize() }.getOrDefault(0L)
            if (sampleSize > maxBufferBytes) {
                throw IOException("Sampel media terlalu besar ($sampleSize byte).")
            }
            if (sampleSize > buffer.capacity()) {
                val capacity = (sampleSize + 64 * 1024)
                    .coerceAtMost(maxBufferBytes)
                    .toInt()
                buffer = ByteBuffer.allocateDirect(capacity)
            }
            val size = extractor.readSampleData(buffer, 0)
            if (size < 0) {
                exhausted.add(part)
                extractor.unselectTrack(part.trackIndex)
                continue
            }
            val sync = extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0
            val flags = if (sync) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
            info.set(0, size, extractor.sampleTime, flags)
            writer.writeSampleData(outputTrack, buffer, info)
            samples++
            extractor.advance()
        }
        writer.stop()
        AppLog.info("merge", "selesai file=${output.name} ukuran=${output.length()} sampel=$samples")
        return output
    } catch (error: Throwable) {
        if (error is kotlinx.coroutines.CancellationException) throw error
        AppLog.error(
            "merge",
            "penggabungan gagal bagian=${parts.joinToString(",") { it.name }}",
            error,
        )
        throw error
    } finally {
        extractors.forEach { runCatching { it.release() } }
        runCatching { muxer?.release() }
    }
}

private data class MediaPart(
    val extractor: MediaExtractor,
    val trackIndex: Int,
    val format: MediaFormat,
)
