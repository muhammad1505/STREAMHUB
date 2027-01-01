package com.streamhub.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class DownloadHelpersTest {
    private fun tempDir(): File =
        Files.createTempDirectory("streamhub-download-test").toFile()

    @Test
    fun resolveYtDlpOutputPrefersManifestInsideTempDir() {
        val dir = tempDir()
        try {
            val old = File(dir, "media.webm").apply { writeText("lama") }
            old.setLastModified(1_000L)
            val newest = File(dir, "media.mp4").apply { writeText("baru") }
            newest.setLastModified(2_000L)
            val manifest = File(dir, "result.txt").apply {
                writeText("${old.absolutePath}\n")
            }

            val result = resolveYtDlpOutput(dir, manifest)

            assertEquals(old.absolutePath, result.absolutePath)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun resolveYtDlpOutputIgnoresSidecarAndOutsidePaths() {
        val dir = tempDir()
        val outside = Files.createTempFile("streamhub-outside", ".mp4").toFile()
        try {
            outside.writeText("luar")
            File(dir, "media.mp4.part").writeText("potongan")
            val media = File(dir, "media.mp4").apply { writeText("isi") }
            File(dir, "media.srt").writeText("teks")
            val manifest = File(dir, "result.txt").apply {
                writeText("${outside.absolutePath}\n${File(dir, "media.srt").absolutePath}\n")
            }

            val result = resolveYtDlpOutput(dir, manifest)

            assertEquals(media.absolutePath, result.absolutePath)
            assertTrue(result.length() > 0)
        } finally {
            outside.delete()
            dir.deleteRecursively()
        }
    }

    @Test
    fun resolveMergedYtDlpOutputDetectsCombinedFileOnly() {
        val dir = tempDir()
        try {
            File(dir, "media.137.mp4").writeText("video")
            File(dir, "media.140.m4a").writeText("audio")
            val manifest = File(dir, "result.txt").apply {
                writeText("${File(dir, "media.137.mp4").absolutePath}\n")
                appendText("${File(dir, "media.140.m4a").absolutePath}\n")
            }

            assertNull(resolveMergedYtDlpOutput(dir, manifest))

            val merged = File(dir, "media.137+140.mp4").apply { writeText("gabung") }
            manifest.appendText("${merged.absolutePath}\n")

            assertNotNull(resolveMergedYtDlpOutput(dir, manifest))
            assertEquals(merged.absolutePath, resolveMergedYtDlpOutput(dir, manifest)?.absolutePath)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun audioConvertPlanMapsFormatsAndBitrate() {
        val mp3 = audioConvertPlan("mp3", 192)
        assertEquals("mp3", mp3.extension)
        assertEquals(
            listOf("-vn", "-c:a", "libmp3lame", "-b:a", "192k"),
            mp3.arguments,
        )

        val aac = audioConvertPlan("M4A", 128)
        assertEquals("m4a", aac.extension)
        assertEquals(
            listOf("-vn", "-c:a", "aac", "-b:a", "128k", "-movflags", "+faststart"),
            aac.arguments,
        )
        assertEquals(aac, audioConvertPlan("aac", 128))

        val opus = audioConvertPlan("opus", 96)
        assertEquals("opus", opus.extension)
        assertEquals(listOf("-vn", "-c:a", "libopus", "-b:a", "96k"), opus.arguments)

        val vorbis = audioConvertPlan("vorbis", 0)
        assertEquals("ogg", vorbis.extension)
        assertEquals(listOf("-vn", "-c:a", "libvorbis"), vorbis.arguments)

        val flac = audioConvertPlan("flac", 320)
        assertEquals("flac", flac.extension)
        assertEquals(listOf("-vn", "-c:a", "flac"), flac.arguments)

        val wav = audioConvertPlan("wav", 320)
        assertEquals("wav", wav.extension)
        assertEquals(listOf("-vn", "-c:a", "pcm_s16le"), wav.arguments)

        assertThrows(IllegalArgumentException::class.java) {
            audioConvertPlan("midi", 128)
        }
    }
}
