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
// WebM, H.264/AV1 + AAC menjadi MP4.
internal fun mergeParts(dir: File): File {
    val parts = dir.listFiles().orEmpty().filter {
        it.isFile && it.name.startsWith("media.") && it.extension in setOf("mp4", "m4a", "webm")
    }
    val extractors = ArrayList<MediaExtractor>()
    var muxer: MediaMuxer? = null
    try {
        // Bagian video dan audio WebM sama-sama berekstensi .webm, jadi dibedakan
        // dari isi treknya.
        var video: Pair<MediaExtractor, MediaFormat>? = null
        var audio: Pair<MediaExtractor, MediaFormat>? = null
        parts.forEach { file ->
            val extractor = MediaExtractor().also { extractors.add(it) }
            extractor.setDataSource(file.absolutePath)
            val format = extractor.getTrackFormat(0)
            extractor.selectTrack(0)
            val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
            if (mime.startsWith("video/")) video = extractor to format
            if (mime.startsWith("audio/")) audio = extractor to format
        }
        val (videoExtractor, videoFormat) = video ?: throw IOException("Bagian video tidak terunduh.")
        val (audioExtractor, audioFormat) = audio ?: throw IOException("Bagian audio tidak terunduh.")
        val webm = videoFormat.getString(MediaFormat.KEY_MIME) == MediaFormat.MIMETYPE_VIDEO_VP9
        val output = File(dir, if (webm) "merged.webm" else "merged.mp4")
        val writer = MediaMuxer(
            output.absolutePath,
            if (webm) {
                MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM
            } else {
                MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
            },
        ).also { muxer = it }
        val tracks = listOf(
            videoExtractor to writer.addTrack(videoFormat),
            audioExtractor to writer.addTrack(audioFormat),
        )
        writer.start()
        val buffer = ByteBuffer.allocate(8 * 1024 * 1024)
        val info = MediaCodec.BufferInfo()
        // Sampel ditulis berselang-seling menurut waktu. Kalau semua video ditulis
        // dulu, penulis WebM menahannya di memori sampai audio datang.
        while (true) {
            val (extractor, track) = tracks
                .filter { it.first.sampleTrackIndex >= 0 }
                .minByOrNull { it.first.sampleTime }
                ?: break
            val size = extractor.readSampleData(buffer, 0)
            if (size < 0) {
                extractor.unselectTrack(0)
                continue
            }
            val sync = extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0
            val flags = if (sync) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
            info.set(0, size, extractor.sampleTime, flags)
            writer.writeSampleData(track, buffer, info)
            extractor.advance()
        }
        writer.stop()
        return output
    } finally {
        extractors.forEach { it.release() }
        muxer?.release()
    }
}
