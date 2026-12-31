package com.streamhub.app

import android.media.MediaCodec
import android.media.MediaExtractor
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

// Gabungkan video MP4 dan audio M4A hasil yt-dlp tanpa FFmpeg.
internal fun mergeParts(dir: File): File {
    val parts = dir.listFiles().orEmpty()
    val inputs = listOf("mp4", "m4a").map { extension ->
        parts.firstOrNull { it.extension == extension }
            ?: throw IOException("Bagian $extension tidak terunduh.")
    }
    val output = File(dir, "merged.mp4")
    val muxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    val extractors = ArrayList<MediaExtractor>()
    try {
        val tracks = inputs.map { file ->
            val extractor = MediaExtractor().also { extractors.add(it) }
            extractor.setDataSource(file.absolutePath)
            extractor.selectTrack(0)
            muxer.addTrack(extractor.getTrackFormat(0))
        }
        muxer.start()
        val buffer = ByteBuffer.allocate(8 * 1024 * 1024)
        val info = MediaCodec.BufferInfo()
        extractors.zip(tracks).forEach { (extractor, track) ->
            while (true) {
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) break
                val sync = extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0
                val flags = if (sync) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                info.set(0, size, extractor.sampleTime, flags)
                muxer.writeSampleData(track, buffer, info)
                extractor.advance()
            }
        }
        muxer.stop()
    } finally {
        extractors.forEach { it.release() }
        muxer.release()
    }
    return output
}
