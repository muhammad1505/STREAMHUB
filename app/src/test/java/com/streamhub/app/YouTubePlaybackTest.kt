package com.streamhub.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.exceptions.AgeRestrictedContentException
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.ExtractionException
import org.schabi.newpipe.extractor.exceptions.GeographicRestrictionException
import org.schabi.newpipe.extractor.exceptions.PaidContentException
import org.schabi.newpipe.extractor.exceptions.PrivateContentException
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import java.io.IOException

class YouTubePlaybackTest {
    private fun track(
        id: String,
        itag: Int,
        mimeType: String,
        codec: String? = null,
        bitrate: Int = 500_000,
        height: Int = 0,
        videoOnly: Boolean = false,
    ) = TrackOption(
        url = "https://example.test/$id",
        itag = itag,
        mimeType = mimeType,
        codec = codec,
        bitrate = bitrate,
        height = height,
        videoOnly = videoOnly,
    )

    @Test
    fun muxedVideoPrefersMp4WithBestResolution() {
        val picked = pickMuxedVideo(
            listOf(
                track("360", 18, "video/mp4", "avc1.42001E", 700_000, 360),
                track("720", 22, "video/mp4", "avc1.64001F", 2_000_000, 720),
                track("1080only", 137, "video/mp4", "avc1.640028", 4_000_000, 1080, videoOnly = true),
                track("webm", 43, "video/webm", "vp8", 1_500_000, 480),
            ),
        )

        assertEquals(22, picked?.itag)
    }

    @Test
    fun muxedVideoReturnsNullWithoutAudioVideoStreams() {
        val picked = pickMuxedVideo(
            listOf(
                track("1080only", 137, "video/mp4", "avc1", 4_000_000, 1080, videoOnly = true),
            ),
        )

        assertNull(picked)
    }

    @Test
    fun videoOnlyPrefersAvcMp4UpTo1080p() {
        val picked = pickVideoOnly(
            listOf(
                track("720", 136, "video/mp4", "avc1.4d401f", 2_000_000, 720, videoOnly = true),
                track("1080", 137, "video/mp4", "avc1.640028", 4_000_000, 1080, videoOnly = true),
                track("1080av1", 399, "video/mp4", "av01.0.08M.08", 5_000_000, 1080, videoOnly = true),
                track("2160", 313, "video/webm", "vp9", 12_000_000, 2160, videoOnly = true),
            ),
        )

        assertEquals(137, picked?.itag)
    }

    @Test
    fun videoOnlyFallsBackToWebmWhenMp4IsMissing() {
        val picked = pickVideoOnly(
            listOf(
                track("480webm", 135, "video/webm", "vp9", 1_000_000, 480, videoOnly = true),
                track("720webm", 247, "video/webm", "vp9", 2_000_000, 720, videoOnly = true),
            ),
        )

        assertEquals(247, picked?.itag)
    }

    @Test
    fun videoOnlyIgnoresResolutionsAbove1080p() {
        val picked = pickVideoOnly(
            listOf(
                track("1440", 271, "video/webm", "vp9", 8_000_000, 1440, videoOnly = true),
            ),
        )

        assertNull(picked)
    }

    @Test
    fun audioPrefersBestBitrateM4a() {
        val picked = pickAudio(
            listOf(
                track("opus", 251, "audio/webm", "opus", 160_000),
                track("m4a128", 140, "audio/mp4", "mp4a.40.2", 128_000),
                track("m4a48", 139, "audio/mp4", "mp4a.40.5", 48_000),
            ),
        )

        assertEquals(140, picked?.itag)
    }

    @Test
    fun audioFallsBackToAnyAudioFormat() {
        val picked = pickAudio(
            listOf(
                track("opuslow", 249, "audio/webm", "opus", 50_000),
                track("opushigh", 251, "audio/webm", "opus", 160_000),
            ),
        )

        assertEquals(251, picked?.itag)
    }

    @Test
    fun errorMessagesMatchUserFacingCauses() {
        assertTrue(
            youtubePlaybackErrorMessage(ReCaptchaException("x", "https://youtube.com"))
                .contains("verifikasi"),
        )
        assertTrue(
            youtubePlaybackErrorMessage(AgeRestrictedContentException("x")).contains("umur"),
        )
        assertTrue(
            youtubePlaybackErrorMessage(GeographicRestrictionException("x"))
                .contains("wilayah"),
        )
        assertTrue(
            youtubePlaybackErrorMessage(PaidContentException("x")).contains("berbayar"),
        )
        assertTrue(
            youtubePlaybackErrorMessage(PrivateContentException("x")).contains("pribadi"),
        )
        assertTrue(
            youtubePlaybackErrorMessage(ContentNotAvailableException("x"))
                .contains("tidak tersedia"),
        )
        assertTrue(
            youtubePlaybackErrorMessage(IOException("x")).contains("koneksi internet"),
        )
        assertTrue(
            youtubePlaybackErrorMessage(ExtractionException("x")).contains("Coba lagi"),
        )
        assertTrue(
            youtubePlaybackErrorMessage(IllegalStateException("x")).contains("Gagal memuat video"),
        )
    }
}
