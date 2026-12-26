package com.streamhub.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeExtrasTest {
    private fun track(
        id: String,
        itag: Int,
        mimeType: String,
        height: Int,
        videoOnly: Boolean = false,
    ) = TrackOption(
        url = "https://example.test/$id",
        itag = itag,
        mimeType = mimeType,
        codec = null,
        bitrate = 500_000,
        height = height,
        videoOnly = videoOnly,
    )

    @Test
    fun qualityHeightsCombinesMuxedAndVideoOnlyWhenAudioExists() {
        val heights = qualityHeights(
            muxedTracks = listOf(track("360", 18, "video/mp4", height = 360)),
            videoOnlyTracks = listOf(
                track("1080", 137, "video/mp4", height = 1080, videoOnly = true),
                track("480", 135, "video/mp4", height = 480, videoOnly = true),
            ),
            hasAudio = true,
        )

        assertEquals(listOf(1080, 480, 360), heights)
    }

    @Test
    fun qualityHeightsSkipsVideoOnlyWithoutAudio() {
        val heights = qualityHeights(
            muxedTracks = listOf(track("360", 18, "video/mp4", height = 360)),
            videoOnlyTracks = listOf(
                track("1080", 137, "video/mp4", height = 1080, videoOnly = true),
            ),
            hasAudio = false,
        )

        assertEquals(listOf(360), heights)
    }

    @Test
    fun qualityHeightsIgnoresAbove1080pAndInvalidTracks() {
        val heights = qualityHeights(
            muxedTracks = listOf(
                track("blank", 19, "video/mp4", height = 720).copy(url = ""),
                track("720", 22, "video/mp4", height = 720),
            ),
            videoOnlyTracks = listOf(
                track("1440", 271, "video/webm", height = 1440, videoOnly = true),
            ),
            hasAudio = true,
        )

        assertEquals(listOf(720), heights)
    }

    @Test
    fun parseTargetRecognizesVideoLinks() {
        val expected = YouTubeDownloadTarget.Video("dQw4w9WgXcQ")
        assertEquals(
            expected,
            parseYouTubeDownloadTarget("https://www.youtube.com/watch?v=dQw4w9WgXcQ"),
        )
        assertEquals(
            expected,
            parseYouTubeDownloadTarget("https://youtu.be/dQw4w9WgXcQ?si=abc"),
        )
        assertEquals(
            expected,
            parseYouTubeDownloadTarget("youtu.be/dQw4w9WgXcQ"),
        )
        assertEquals(
            expected,
            parseYouTubeDownloadTarget("https://www.youtube.com/shorts/dQw4w9WgXcQ"),
        )
        assertEquals(
            expected,
            parseYouTubeDownloadTarget(
                "https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=PL123",
            ),
        )
    }

    @Test
    fun parseTargetRecognizesPlaylistLinks() {
        assertEquals(
            YouTubeDownloadTarget.Playlist("https://www.youtube.com/playlist?list=PL123"),
            parseYouTubeDownloadTarget("https://www.youtube.com/playlist?list=PL123"),
        )
    }

    @Test
    fun parseTargetRejectsOtherHostsAndInvalidIds() {
        assertNull(parseYouTubeDownloadTarget("https://example.com/watch?v=dQw4w9WgXcQ"))
        assertNull(parseYouTubeDownloadTarget("https://www.youtube.com/watch?v=pendek"))
        assertNull(parseYouTubeDownloadTarget(""))
        assertNull(parseYouTubeDownloadTarget("https://www.youtube.com/playlist"))
    }

    @Test
    fun formatCountUsesIndonesianShortSuffix() {
        assertEquals("999", formatCount(999))
        assertEquals("1,2 rb", formatCount(1_200))
        assertEquals("2 jt", formatCount(2_000_000))
        assertEquals("-", formatCount(-1))
    }

    @Test
    fun sanitizeFileNameRemovesUnsafeCharacters() {
        val cleaned = sanitizeFileName("Belajar/Kotlin: Cepat? \"Seru\" ")
        assertFalse(cleaned.contains('/'))
        assertFalse(cleaned.contains(':'))
        assertFalse(cleaned.contains('?'))
        assertFalse(cleaned.contains('"'))
        assertTrue(cleaned.startsWith("Belajar Kotlin"))
    }

    @Test
    fun formatDurationUsesClockFormat() {
        assertEquals("0:00", formatDuration(0))
        assertEquals("1:05", formatDuration(65))
        assertEquals("1:02:05", formatDuration(3725))
        assertEquals("", formatDuration(-1))
    }

    @Test
    fun localizeUploadDateTranslatesEnglishRelativeTime() {
        assertEquals("5 hari lalu", localizeUploadDate("5 days ago"))
        assertEquals("Disiarkan 21 jam lalu", localizeUploadDate("Streamed 21 hours ago"))
        assertEquals("2 hari yang lalu", localizeUploadDate("2 hari yang lalu"))
        assertEquals("", localizeUploadDate("  "))
    }

    @Test
    fun commentInitialSkipsAtSymbol() {
        assertEquals("J", commentInitial("@JetpackGamer456"))
        assertEquals("A", commentInitial("  @andi  "))
        assertEquals("?", commentInitial("@"))
        assertEquals("?", commentInitial(""))
    }

    @Test
    fun cleanYouTubeDescriptionRemovesHtmlAndNormalizesLines() {
        val raw = "Halo<br>Dunia <a href=\"https://contoh.test\">tautan</a> &amp; lagi<br><br><br>Selesai"
        val cleaned = cleanYouTubeDescription(raw)
        assertEquals("Halo\nDunia tautan & lagi\n\nSelesai", cleaned)
    }
}
